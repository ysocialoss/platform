import { parseArgs } from "node:util";
import { fileURLToPath } from "node:url";
import { migrate } from "drizzle-orm/node-postgres/migrator";
import { env } from "../config.ts";
import { createDatabase, pool } from "../db/index.ts";
import { markSeeded, profiles, resetSchema, seed, seededWith, type ProfileName } from "./seed.ts";

const MIGRATION_LOCK = 7_001_000;
const { values } = parseArgs({
  options: {
    profile: { type: "string", default: "standard" },
    reset: { type: "boolean", default: false },
    nonce: { type: "string" },
  },
});

const client = await pool.connect();
try {
  if (!env.STAGING_LOGIN) throw new Error("Seeding only runs with STAGING_LOGIN=true");
  if (!(values.profile in profiles)) throw new Error(`Unknown profile ${values.profile}, use one of ${Object.keys(profiles).join(", ")}`);
  await client.query("SELECT pg_advisory_lock($1)", [MIGRATION_LOCK]);
  if (values.nonce && await seededWith(client, values.nonce)) {
    console.info({ event: "staging_seed_skipped", nonce: values.nonce });
  } else {
    if (values.reset) await resetSchema(client);
    await migrate(createDatabase(client), { migrationsFolder: fileURLToPath(new URL("../../drizzle", import.meta.url)) });
    const { rows: [existing] } = await client.query("SELECT count(*)::int AS count FROM users");
    if (existing.count > 0) throw new Error("Database already has users, pass --reset to replace them");
    await seed(client, values.profile as ProfileName);
    if (values.nonce) await markSeeded(client, values.nonce, values.profile as ProfileName);
    console.info({ event: "staging_seeded", profile: values.profile, nonce: values.nonce });
  }
} catch (error) {
  console.error("Seeding failed", error);
  process.exitCode = 1;
} finally {
  client.release(true);
  await pool.end();
}
