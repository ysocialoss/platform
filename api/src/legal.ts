import { Router } from "express";
import { env } from "./config.ts";
import { AuthError } from "./auth/provider.ts";
import { hashMatcher } from "./safety/hash-match.ts";
import { termsClauses, termsVersion } from "./terms.ts";

export const legalCategories = [
  "child_sexual_abuse",
  "terrorism",
  "threats",
  "incitement",
  "insult_defamation",
  "unconstitutional_symbols",
  "privacy_violation",
  "intellectual_property",
  "fraud",
  "youth_protection",
  "other",
] as const;

export function contactAddresses() {
  return {
    privacy: env.PRIVACY_EMAIL ?? env.OPERATOR_EMAIL ?? null,
    abuse: env.ABUSE_EMAIL ?? env.OPERATOR_EMAIL ?? null,
  };
}

const router = Router();

router.get("/operator", (_req, res) => {
  if (!env.OPERATOR_NAME || !env.OPERATOR_ADDRESS || !env.OPERATOR_EMAIL)
    throw new AuthError(503, "operator_not_configured");
  res.set("Cache-Control", "public, max-age=300");
  res.json({
    name: env.OPERATOR_NAME,
    address: env.OPERATOR_ADDRESS.split("|").map((line) => line.trim()).filter(Boolean),
    email: env.OPERATOR_EMAIL,
    hashMatching: hashMatcher() !== null,
    contacts: contactAddresses(),
  });
});

router.get("/terms", (_req, res) => {
  res.json({ version: termsVersion, clauses: termsClauses, legalCategories });
});

export default router;
