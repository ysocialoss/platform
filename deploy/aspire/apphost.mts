// Local staging environment: the API, web and admin from this checkout with their own Postgres, file
// storage, LiveKit and a mocked NSFW check, seeded with the test accounts of the shared staging.
// See README.md.

import { createECDH, createHash } from "node:crypto";
import { existsSync, readFileSync, writeFileSync } from "node:fs";
import {
  createBuilder,
  EndpointProperty,
  InputType,
  refExpr,
  type GenerateParameterDefault,
} from "./.aspire/modules/aspire.mjs";
import { passwordVariable, personaNames } from "../../api/src/staging/personas.ts";

// Cookies ignore ports, so web and admin need different hostnames to keep separate sessions. Browsers
// resolve *.localhost to this PC. The API compares origins exactly, so the addresses are fixed.
const webOrigin = "http://web.ysocial.localhost:3000";
const adminOrigin = "http://admin.ysocial.localhost:3200";

const bucketName = "ysocial-media";
const livekitKey = "staging";
const frozen = { installArgs: ["--frozen-lockfile"] };

// Every checkout keeps its own data, because branches can have different migrations.
const checkout = createHash("sha256").update(import.meta.dirname).digest("hex").slice(0, 8);
const volume = (name: string) => ({ name: `ysocial-staging-${checkout}-${name}` });

const builder = await createBuilder();

// Generated on the first start and kept in Aspire's user secrets.
const generated = (name: string, minLength: number, characters: GenerateParameterDefault = {}) =>
  builder.addParameterWithGeneratedValue(
    name,
    { minLength, special: false, ...characters },
    { secret: true, persist: true },
  );

const personaPassword = await generated("persona-password", 20)
  .withDescription("Password of every test account, on web and admin");
// The API wants 64 hex digits, and decimal digits are valid hex.
const sessionKey = await generated("session-encryption-key", 64, { lower: false, upper: false });
const livekitSecret = await generated("livekit-secret", 40);
const storageAccessKey = await generated("storage-access-key", 20);
const storageSecretKey = await generated("storage-secret-key", 40);

// Web Push needs a matching key pair, which Aspire cannot generate. Subscriptions only work with the pair
// they were made with, so it is kept in this checkout like the database.
const vapidFile = new URL("vapid-keys.json", import.meta.url);
if (!existsSync(vapidFile)) {
  const pair = createECDH("prime256v1");
  const publicKey = pair.generateKeys("base64url");
  // Leading zeros are dropped, but the API wants all 32 bytes.
  const privateKey = Buffer.from(pair.getPrivateKey("hex").padStart(64, "0"), "hex").toString("base64url");
  writeFileSync(vapidFile, `${JSON.stringify({ publicKey, privateKey }, null, 2)}\n`, { mode: 0o600 });
}
const vapid = JSON.parse(readFileSync(vapidFile, "utf8")) as { publicKey: string; privateKey: string };

const postgres = await builder.addPostgres("postgres").withDataVolume(volume("postgres"));
const database = await postgres.addDatabase("ysocial");

const storage = await builder
  .addRustFs("rustfs", { accessKey: storageAccessKey, secretKey: storageSecretKey })
  .withDataVolume(volume("rustfs"));
const bucket = await storage.addBucket(bucketName);

const nsfwMock = await builder
  .addNodeApp("nsfw-mock", "nsfw-mock", "server.mjs")
  .withHttpEndpoint({ env: "PORT" })
  .withHttpHealthCheck({ path: "/" })
  .withHttpCommand("/mode/reject-next", "Reject next image", {
    commandName: "reject-next",
    methodName: "POST",
    iconName: "ImageProhibited",
    isHighlighted: true,
  })
  .withHttpCommand("/mode/reject", "Reject all images", {
    commandName: "reject",
    methodName: "POST",
    iconName: "Prohibited",
  })
  .withHttpCommand("/mode/fail", "Fail all checks", {
    commandName: "fail",
    methodName: "POST",
    iconName: "ErrorCircle",
  })
  .withHttpCommand("/mode/allow", "Allow all images", {
    commandName: "allow",
    methodName: "POST",
    iconName: "CheckmarkCircle",
    isHighlighted: true,
  });

// The seeder skips a nonce it has already used, so restarts keep the data and a new nonce replaces it.
let seedRun = { profile: "standard", nonce: "1" };
const seed = await builder
  .addNodeApp("seed", "../../api", "src/staging/cli.ts")
  .withPnpm(frozen)
  .withArgsCallback(async (context) => {
    const args = await context.args();
    for (const arg of ["--reset", "--profile", seedRun.profile, "--nonce", seedRun.nonce]) {
      await args.add(arg);
    }
  })
  .waitFor(database);

// A skipped seed does not migrate, so new migrations of this checkout are applied here.
const migrate = await builder
  .addExecutable("migrate", "node", "../../api", ["src/db/migrate.ts"])
  .waitForCompletion(seed);

// Not `pnpm dev`, which watches all of api/. On Windows even reading a file there can count as a change,
// so the first voice message would start FFmpeg and restart the API in the middle of the upload.
const api = await builder
  .addExecutable("api", "node", "../../api", ["--inspect", "--watch", "src/app.ts"])
  .withHttpEndpoint({ port: 3100, env: "PORT" })
  .withHttpHealthCheck({ path: "/ready" })
  .waitForCompletion(migrate)
  .waitFor(bucket)
  .waitFor(nsfwMock);

// Media over TCP only: WSL does not forward UDP to localhost, so UDP would not reach the container.
const livekit = await builder
  .addContainer("livekit", { image: "livekit/livekit-server", tag: "v1.14.1" })
  .withHttpEndpoint({ port: 7880, targetPort: 7880 })
  .withEndpoint({ name: "media", scheme: "tcp", port: 7881, targetPort: 7881, isProxied: false })
  .withHttpHealthCheck({ path: "/" })
  .withEnvironment("LIVEKIT_CONFIG", refExpr`port: 7880
rtc:
  tcp_port: 7881
  force_tcp: true
  node_ip: 127.0.0.1
keys:
  ${livekitKey}: ${livekitSecret}
webhook:
  api_key: ${livekitKey}
  urls:
    - ${await api.getEndpoint("http")}/webhooks/livekit
`);
await api.waitFor(livekit);

for (const resource of [seed, migrate, api]) {
  await resource
    .withEnvironment("DATABASE_URL", await database.uriExpression())
    .withEnvironment("NODE_ENV", "development")
    .withEnvironment("STAGING_LOGIN", "true")
    .withEnvironment("APP_ORIGIN", webOrigin)
    .withEnvironment("ADMIN_ORIGIN", adminOrigin);
}

const livekitEndpoint = await livekit.getEndpoint("http");
await api
  .withEnvironment("SESSION_ENCRYPTION_KEY", sessionKey)
  .withEnvironment("NSFW_CHECK_URL", await nsfwMock.getEndpoint("http"))
  .withEnvironment("R2_ENDPOINT", await storage.getEndpoint("http"))
  .withEnvironment("R2_ACCOUNT_ID", "0".repeat(32))
  .withEnvironment("R2_BUCKET", bucketName)
  .withEnvironment("R2_ACCESS_KEY_ID", storageAccessKey)
  .withEnvironment("R2_SECRET_ACCESS_KEY", storageSecretKey)
  .withEnvironment("LIVEKIT_URL", refExpr`ws://${await livekitEndpoint.property(EndpointProperty.HostAndPort)}`)
  .withEnvironment("LIVEKIT_API_URL", livekitEndpoint)
  .withEnvironment("LIVEKIT_API_KEY", livekitKey)
  .withEnvironment("LIVEKIT_API_SECRET", livekitSecret)
  .withEnvironment("VAPID_PUBLIC_KEY", vapid.publicKey)
  .withEnvironment("VAPID_PRIVATE_KEY", vapid.privateKey)
  .withEnvironment("VAPID_SUBJECT", "https://ysocial.cc")
  // All test accounts share this PC's address, so the default of 600 would lock them out together.
  .withEnvironment("RATE_LIMIT_IP_PER_MINUTE", "6000")
  // The defaults point at the production CNS.
  .withEnvironment("CNS_DISCOVERY_URL", "https://api.cns-preview.de/.well-known/openid-configuration")
  .withEnvironment("CNS_LOGIN_URL", "https://accounts.cns-preview.de/login")
  .withEnvironment("CNS_API_ORIGIN", "https://api.cns-preview.de");
for (const persona of personaNames) {
  await api.withEnvironment(passwordVariable(persona), personaPassword);
}

await seed.withCommand("reset-test-data", "Reset test data", async (context) => {
  const profile = await context.arguments().requiredValue("profile");
  const commands = await context.services().getResourceCommandService();
  // Fails when the API is not running, which is fine.
  await commands.executeCommandAsync("api", "stop");
  seedRun = { profile, nonce: String(Date.now()) };
  for (const resource of ["seed", "migrate", "api"]) {
    const result = await commands.executeCommandAsync(resource, "start");
    if (!result.success) return { success: false, message: `Could not start ${resource}. ${result.message ?? ""}` };
  }
  return { success: true, message: `Seeded the ${profile} profile. Log in again on web and admin.` };
}, {
  commandOptions: {
    description: "Deletes all data in the database and seeds it again",
    confirmationMessage: "Delete all data in this environment's database and seed it again?",
    iconName: "ArrowReset",
    isHighlighted: true,
    arguments: [{
      name: "profile",
      label: "Profile",
      inputType: InputType.Choice,
      required: true,
      value: "standard",
      options: ["standard", "minimal", "bulk", "compliance"].map((name) => ({ key: name, value: name })),
    }],
  },
});

const frontend = (name: string, directory: string, origin: string, loginPath: string) =>
  builder
    .addViteApp(name, directory)
    .withPnpm(frozen)
    .withHttpEndpointCallback(async (endpoint) => {
      await endpoint.port.set(Number(new URL(origin).port));
    })
    .withHttpHealthCheck({ path: "/" })
    .withUrlForEndpoint("http", async (url) => {
      url.url = new URL(loginPath, origin).href;
    })
    .withEnvironment("API_URL", api.getEndpoint("http"))
    .waitFor(api);

const sharedBuild = await builder.addExecutable("shared-build", "node", "../../web", ["scripts/shared.mjs"]);
await frontend("web", "../../web", webOrigin, "/staging")
  .withEnvironment("SHARED_PREBUILT", "1")
  .waitForCompletion(sharedBuild);
await frontend("admin", "../../web-admin", adminOrigin, "/");

await builder.build().run();
