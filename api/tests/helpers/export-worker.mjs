import { mock } from "node:test";
import { setTimeout as sleep } from "node:timers/promises";
import { fakeR2 } from "./fake-r2.mjs";

const { pool } = await import("../../src/db/index.ts");
const { avatarStorage } = await import("../../src/storage/r2.ts");
const { processDataExport } = await import("../../src/data-export-jobs.ts");
fakeR2({ mock }, avatarStorage, { missingIs404: true });

for (;;) {
  const { rows: [{ open }] } = await pool.query("SELECT count(*)::int AS open FROM data_exports WHERE status IN ('queued', 'running')");
  if (!open) break;
  if (!await processDataExport()) await sleep(20);
}
await pool.end();
