// Stand-in for the NSFW image scanner behind NSFW_CHECK_URL (see api/src/image-moderation.ts).
//
//   GET  /             health check, returns the current mode
//   POST /v1/detect    answers one image check according to the mode
//   POST /mode/<mode>  switches the mode; the Aspire dashboard has a button for each
//
// The API re-encodes every image and always sends it as image.avif, so the answer cannot depend on
// the upload. It depends on the mode instead, which is "allow" again after a restart.

import { createServer } from "node:http";
import { Readable } from "node:stream";

const modes = {
  allow: "Every image passes",
  reject: "Every image is rejected",
  "reject-next": "The next image is rejected, later ones pass",
  fail: "Every check fails with HTTP 503",
};
let mode = "allow";

const status = () => ({ mode, description: modes[mode] });

async function readImage(req) {
  const headers = { "Content-Type": req.headers["content-type"] ?? "" };
  const form = await new Response(Readable.toWeb(req), { headers }).formData();
  const file = form.get("file");
  return file instanceof File && file.size > 0 ? file : null;
}

async function answer(req) {
  const { pathname } = new URL(req.url, "http://localhost");
  if (req.method === "GET" && pathname === "/") return [200, status()];

  if (req.method === "POST" && pathname.startsWith("/mode/")) {
    const next = pathname.slice("/mode/".length);
    if (!Object.hasOwn(modes, next)) return [404, { error: `Unknown mode, use one of ${Object.keys(modes).join(", ")}` }];
    mode = next;
    console.info(modes[mode]);
    return [200, status()];
  }

  if (req.method === "POST" && pathname === "/v1/detect") {
    const image = await readImage(req).catch(() => null);
    if (!image) return [422, { error: 'Expected a multipart upload with an image in "file"' }];
    const current = mode;
    if (current === "reject-next") mode = "allow";
    const rejected = current === "reject" || current === "reject-next";
    console.info(`${current}: ${image.type}, ${image.size} bytes`);
    if (current === "fail") return [503, { error: "The scanner is unavailable" }];
    return [200, { is_nsfw: rejected, confidence_percentage: rejected ? 97.5 : 1 }];
  }

  return [404, { error: "Not found" }];
}

const server = createServer(async (req, res) => {
  const [code, body] = await answer(req);
  res.writeHead(code, { "Content-Type": "application/json" }).end(JSON.stringify(body));
});
server.listen({ port: Number(process.env.PORT ?? 8000), host: "localhost" }, () => {
  console.info(`NSFW mock listening on port ${server.address().port}`);
});
