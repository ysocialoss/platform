// Builds the shared Kotlin Multiplatform library (../shared) for the browser.
//
//   node scripts/shared.mjs           build once (Gradle skips it when nothing changed)
//   node scripts/shared.mjs --watch   rebuild whenever the Kotlin sources change
//
// Set SHARED_PREBUILT=1 to skip the build when the output is already in place

import { spawnSync } from "node:child_process";
import path from "node:path";
import { fileURLToPath } from "node:url";

const sharedDir = path.resolve(
  path.dirname(fileURLToPath(import.meta.url)),
  "..",
  "..",
  "shared",
);
if (process.env.SHARED_PREBUILT === "1") process.exit(0);

const gradlew = path.join(
  sharedDir,
  process.platform === "win32" ? "gradlew.bat" : "gradlew",
);
const args = [
  ":sharedLogic:jsBrowserProductionLibraryDistribution",
  "--console=plain",
];
if (process.argv.includes("--watch")) args.push("--continuous");

// .bat files need a shell on Windows, which needs the path quoted.
const windows = process.platform === "win32";
const result = spawnSync(windows ? `"${gradlew}"` : gradlew, args, {
  cwd: sharedDir,
  stdio: "inherit",
  shell: windows,
});
if (result.error) {
  console.error(
    `Could not run Gradle in ${sharedDir}: ${result.error.message}`,
  );
  process.exit(1);
}
process.exit(result.status ?? 1);
