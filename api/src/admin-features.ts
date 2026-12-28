import { Router } from "express";
import { requireStaff } from "./admin-access.ts";
import signups from "./admin-feature-signups.ts";
import eventsFeature from "./admin-feature-events.ts";

type Feature = { id: string; title: string; description: string; router: Router };

const features: Feature[] = [
  {
    id: "signups",
    title: "Signups",
    description: "Pause new accounts, for example during a spam wave.",
    router: signups,
  },
  {
    id: "events",
    title: "Events",
    description: "Contests with stages, submissions, voting and results.",
    router: eventsFeature,
  },
];

const router = Router();

router.get("/", async (req, res) => {
  await requireStaff(req);
  res.json({ features: features.map(({ id, title, description }) => ({ id, title, description })) });
});

for (const feature of features) router.use(`/${feature.id}`, feature.router);

export default router;
