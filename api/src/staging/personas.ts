export const stagingIssuer = "staging";
export const stagingScope = "staging";

export type PersonaState = "onboarding" | "waiting" | "active" | "banned";

export type Persona = {
  name: string;
  displayName: string;
  role: "user" | "moderator" | "admin";
  state: PersonaState;
  description: string;
};

export const personas = [
  { name: "newbie", displayName: "Newbie", role: "user", state: "onboarding", description: "Signed in, has not created a profile yet" },
  { name: "waiting", displayName: "Waiting", role: "user", state: "waiting", description: "Has a profile and waits for approval" },
  { name: "creator", displayName: "Creator", role: "user", state: "active", description: "Writes many posts, replies and polls" },
  { name: "popular", displayName: "Popular", role: "user", state: "active", description: "Many followers and a full notification inbox" },
  { name: "blocker", displayName: "Blocker", role: "user", state: "active", description: "Has blocked @blocked" },
  { name: "blocked", displayName: "Blocked", role: "user", state: "active", description: "Is blocked by @blocker" },
  { name: "moderator", displayName: "Moderator", role: "moderator", state: "active", description: "Moderator with open reports in the queue" },
  { name: "admin", displayName: "Admin", role: "admin", state: "active", description: "Full admin rights" },
  { name: "suspended", displayName: "Suspended", role: "user", state: "banned", description: "Banned account" },
] as const satisfies readonly Persona[];

export type PersonaName = (typeof personas)[number]["name"];

export const personaNames = personas.map((persona) => persona.name) as [PersonaName, ...PersonaName[]];

export const passwordVariable = (name: string) => `SEED_PASSWORD_${name.toUpperCase().replaceAll("-", "_")}`;

export function personaPassword(name: string) {
  const value = process.env[passwordVariable(name)];
  return value && value.length >= 12 ? value : null;
}
