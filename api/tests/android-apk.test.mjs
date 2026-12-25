import assert from "node:assert/strict";
import { once } from "node:events";
import test from "node:test";
import express from "express";
import { androidRouter, createApkResolver } from "../src/android-apk.ts";

const apk = "https://github.com/ysocialoss/platform/releases/download/android-v0.2.0/ysocial-0.2.0.apk";
const manifest = (url) => async () => Response.json({ versionCode: 200, url });

test.beforeEach((t) => t.mock.method(console, "error", () => {}));

test("resolves the APK named by latest.json and caches it for five minutes", async () => {
  let time = 1_000;
  let calls = 0;
  const resolve = createApkResolver(async () => {
    calls++;
    return Response.json({ url: apk });
  }, () => time);
  assert.deepEqual(await Promise.all([resolve(), resolve()]), [apk, apk]);
  time += 299_000;
  assert.equal(await resolve(), apk);
  assert.equal(calls, 1);
  time += 2_000;
  assert.equal(await resolve(), apk);
  assert.equal(calls, 2);
});

test("keeps the last APK while the manifest is unreachable and retries", async () => {
  let time = 1_000;
  let fail = false;
  let calls = 0;
  const resolve = createApkResolver(async () => {
    calls++;
    if (fail) throw new Error("offline");
    return Response.json({ url: apk });
  }, () => time);
  await resolve();
  fail = true;
  time += 301_000;
  assert.equal(await resolve(), apk);
  assert.equal(await resolve(), apk);
  assert.equal(calls, 2);
  time += 31_000;
  await resolve();
  assert.equal(calls, 3);
});

test("refuses links that leave the release downloads", async () => {
  for (const url of [
    "https://example.com/ysocial.apk",
    "https://github.com/someone/else/releases/download/v1/a.apk",
    "https://github.com/ysocialoss/platform/releases/download/../../../../someone/else.apk",
  ]) {
    assert.equal(await createApkResolver(manifest(url))(), null, url);
  }
  assert.equal(await createApkResolver(async () => new Response("", { status: 404 }))(), null);
});

test("GET /apk redirects to the APK or reports that there is none", async (t) => {
  for (const [url, status, location] of [[apk, 302, apk], [null, 502, null]]) {
    const app = express();
    app.use(androidRouter(async () => url));
    const server = app.listen(0, "127.0.0.1");
    await once(server, "listening");
    t.after(() => server.close());
    const response = await fetch(`http://127.0.0.1:${server.address().port}/apk`, { redirect: "manual" });
    assert.equal(response.status, status);
    assert.equal(response.headers.get("location"), location);
    assert.equal(response.headers.get("cache-control"), "no-store");
  }
});
