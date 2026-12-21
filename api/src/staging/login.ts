import { createHash, timingSafeEqual } from "node:crypto";
import { Router } from "express";
import { and, eq, isNull } from "drizzle-orm";
import { z } from "zod";
import { db } from "../db/index.ts";
import { authIdentities, authSessions } from "../db/schema.ts";
import { env } from "../config.ts";
import { AuthError } from "../auth/provider.ts";
import { requireExactOrigin } from "../auth/request.ts";
import { encrypt, hash, random } from "../auth/secrets.ts";
import { cookieOptions } from "../auth.ts";
import { limitIp } from "../rate-limits.ts";
import { personaNames, personaPassword, personas, stagingIssuer, stagingScope } from "./personas.ts";

const router = Router();
const duration = 30 * 86400000;

const digest = (value: string) => createHash("sha256").update(value).digest();
const matches = (given: string, expected: string) => timingSafeEqual(digest(given), digest(expected));

router.get("/staging/personas", (_req, res) => {
  res.set("Cache-Control", "no-store");
  res.json({
    personas: personas
      .filter((persona) => personaPassword(persona.name) !== null)
      .map(({ name, description, role, state }) => ({ name, description, role, state })),
  });
});

router.post("/staging/login", async (req, res) => {
  res.set({ "Cache-Control": "no-store", "Referrer-Policy": "no-referrer" });
  const input = z.strictObject({
    persona: z.enum(personaNames),
    password: z.string().min(1).max(256),
    client: z.enum(["web", "admin", "app"]).default("web"),
  }).safeParse(req.body);
  if (!input.success) throw new AuthError(400, "invalid_staging_login");
  const { persona, password, client } = input.data;
  const origin = client === "admin" ? env.ADMIN_ORIGIN : env.APP_ORIGIN;
  if (!origin) throw new AuthError(503, "admin_login_not_configured");
  if (client !== "app") requireExactOrigin(req, origin);
  await limitIp("staging_login", req);
  const expected = personaPassword(persona);
  if (!expected || !matches(password, expected)) throw new AuthError(401, "invalid_staging_login");
  const [identity] = await db
    .update(authIdentities)
    .set({ lastSignInAt: new Date() })
    .where(and(eq(authIdentities.issuer, stagingIssuer), eq(authIdentities.subject, persona), isNull(authIdentities.deletedAt)))
    .returning({ id: authIdentities.id, sessionVersion: authIdentities.sessionVersion, userId: authIdentities.userId });
  if (!identity) throw new AuthError(401, "invalid_staging_login");
  const token = random();
  const expiresAt = new Date(Date.now() + duration);
  await db.insert(authSessions).values({
    tokenHash: hash(token),
    identityId: identity.id,
    sessionVersion: identity.sessionVersion,
    encryptedTokens: encrypt({ access_token: random(), refresh_token: random(), token_type: "Bearer", expires_in: 86400, scope: stagingScope }),
    refreshAfter: expiresAt,
    expiresAt,
  });
  if (client === "app") {
    res.json({ token, expiresAt: expiresAt.toISOString(), needsOnboarding: !identity.userId });
    return;
  }
  res.cookie("session", token, { ...cookieOptions(origin), maxAge: duration });
  res.json({ needsOnboarding: !identity.userId });
});

export default router;
