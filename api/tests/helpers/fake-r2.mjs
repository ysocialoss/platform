import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { Readable } from "node:stream";

const types = { avif: "image/avif", png: "image/png", gif: "image/gif", webp: "image/webp", m4a: "audio/mp4", ogg: "audio/ogg" };
const listing = (keys) => `<ListBucketResult xmlns="http://s3.amazonaws.com/doc/2006-03-01/"><IsTruncated>false</IsTruncated>${keys
  .map((key) => `<Contents><Key>${key}</Key><LastModified>2020-01-01T00:00:00.000Z</LastModified></Contents>`)
  .join("")}</ListBucketResult>`;
const reply = (statusCode, body, headers = {}) => ({ response: { statusCode, headers, body: Readable.from([body]) } });

const xml = (body) => reply(200, Buffer.from(body), { "content-type": "application/xml" });
const notFound = () => reply(404, Buffer.from("<Error><Code>NoSuchKey</Code><Message>missing</Message></Error>"), { "content-type": "application/xml" });

/**
 * Replaces only R2's HTTP transport with an in-memory bucket; AWS request serialization and
 * everything above it stay real. Returns the bucket (key → Buffer) for assertions.
 *
 * - `keys`: every object key the code under test touches must match it.
 * - `onPut(request, key)` / `onDelete(key)`: extra checks or simulated failures (throw).
 * - `allowMissing`: GET of an unknown key returns an empty body instead of failing the test.
 */
export function fakeR2(t, storage, { keys, onPut, onGet, onDelete, uploads = new Map(), missingIs404 = false, allowMissing = false } = {}) {
  const objects = new Map();
  t.mock.method(storage.client.config.requestHandler, "handle", async (request) => {
    assert.match(request.hostname, /\.eu\.r2\.cloudflarestorage\.com$/);
    if (request.query?.["list-type"] === "2") {
      const matching = [...objects.keys()].filter((key) => key.startsWith(request.query.prefix));
      return reply(200, Buffer.from(listing(matching)), { "content-type": "application/xml" });
    }
    const key = decodeURIComponent(request.path.split("/").slice(-2).join("/"));
    if (keys) assert.match(key, keys);
    const uploadId = request.query?.uploadId;
    if (request.method === "POST" && request.query?.uploads !== undefined) {
      const id = randomUUID();
      uploads.set(id, { key, parts: new Map() });
      return xml(`<InitiateMultipartUploadResult><UploadId>${id}</UploadId></InitiateMultipartUploadResult>`);
    }
    if (request.method === "PUT" && uploadId) {
      await onPut?.(request, key);
      assert.ok(uploads.has(uploadId), "unknown upload");
      uploads.get(uploadId).parts.set(Number(request.query.partNumber), Buffer.from(request.body));
      return reply(200, Buffer.alloc(0), { etag: `"${request.query.partNumber}"` });
    }
    if (request.method === "POST" && uploadId) {
      const upload = uploads.get(uploadId);
      assert.ok(upload, "unknown upload");
      const parts = [...upload.parts].sort(([a], [b]) => a - b).map(([, body]) => body);
      assert.ok(parts.slice(0, -1).every((part) => part.length === parts[0].length && part.length >= 5 * 1024 * 1024), "R2 needs equal parts of at least 5 MiB");
      objects.set(key, Buffer.concat(parts));
      uploads.delete(uploadId);
      return xml("<CompleteMultipartUploadResult><ETag>done</ETag></CompleteMultipartUploadResult>");
    }
    if (request.method === "DELETE" && uploadId) {
      uploads.delete(uploadId);
      return reply(204, Buffer.alloc(0));
    }
    if (request.method === "PUT") {
      await onPut?.(request, key);
      objects.set(key, Buffer.from(request.body));
      return reply(200, Buffer.alloc(0));
    }
    if (request.method === "DELETE") {
      await onDelete?.(key);
      objects.delete(key);
      return reply(204, Buffer.alloc(0));
    }
    assert.equal(request.method, "GET");
    await onGet?.(request, key);
    if (missingIs404 && !objects.has(key)) return notFound();
    if (!allowMissing) assert.ok(objects.has(key), "missing object " + key);
    const type = types[key.split(".").pop()] ?? "application/octet-stream";
    const range = /^bytes=(\d+)-(\d+)$/.exec(request.headers.range ?? "");
    if (range) return reply(206, objects.get(key).subarray(Number(range[1]), Number(range[2]) + 1), { "content-type": type });
    return reply(200, objects.get(key) ?? Buffer.alloc(0), { "content-type": type });
  });
  return objects;
}
