const blocked = [
  "admin", "administrator", "mod", "moderator", "staff", "team", "owner", "official", "verified",
  "sysadmin", "superuser", "root",
  "help", "helpdesk", "support", "contact", "info", "feedback", "abuse", "report", "safety",
  "security", "trust", "legal", "privacy", "terms", "dmca", "copyright", "appeals", "compliance",
  "billing", "payments", "sales",
  "system", "api", "www", "mail", "email", "postmaster", "webmaster", "hostmaster", "noreply", "bot",
  "ysocial", "news", "announcements", "updates", "status",
  "everyone", "all", "here", "anonymous", "deleted", "null", "undefined", "me", "settings",
  "suggestions", "pronouns",
];

const withoutUnderscores = (handle: string) => handle.replaceAll("_", "");
const blockedSet = new Set(blocked.map(withoutUnderscores));

export const isBlockedHandle = (handle: string) => blockedSet.has(withoutUnderscores(handle));
