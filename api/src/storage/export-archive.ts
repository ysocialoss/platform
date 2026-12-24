import { createCipheriv, createDecipheriv, randomBytes, randomUUID } from "node:crypto";
import {
  AbortMultipartUploadCommand,
  CompleteMultipartUploadCommand,
  CreateMultipartUploadCommand,
  GetObjectCommand,
  S3Client,
  UploadPartCommand,
} from "@aws-sdk/client-s3";
import { Zip, ZipDeflate, ZipPassThrough } from "fflate";
import { decryptJson, encrypt } from "../auth/secrets.ts";
import { env } from "../config.ts";
import { avatarStorage, requireAvatarStorage, within } from "./r2.ts";

const frameBytes = 1024 * 1024;
const tagBytes = 16;
const framesPerUpload = 8;
// fflate writes no ZIP64 records, so every archive has to stay well below 4 GiB.
export const defaultPartBytes = 1024 ** 3;

const client = avatarStorage && env.R2
  ? new S3Client({
      ...env.R2,
      maxAttempts: 3,
      requestHandler: avatarStorage.client.config.requestHandler,
      requestChecksumCalculation: "WHEN_REQUIRED",
      responseChecksumValidation: "WHEN_REQUIRED",
    })
  : null;

function storage() {
  const { bucket } = requireAvatarStorage();
  return { client: client!, bucket };
}

export const newArchiveKey = () => randomBytes(32);
export const wrapArchiveKey = (key: Buffer) => encrypt({ key: key.toString("base64") });
export const unwrapArchiveKey = (value: string) =>
  Buffer.from((decryptJson(value) as { key: string }).key, "base64");

// The part, position and end marker are bound into the nonce, so frames cannot be reordered or cut off.
function nonce(part: number, frame: number, last: boolean) {
  const value = Buffer.alloc(12);
  value.writeUInt32BE(part, 0);
  value.writeUInt32BE(frame, 4);
  value[8] = last ? 1 : 0;
  return value;
}

export async function abortUpload(objectKey: string, uploadId: string) {
  const { client, bucket } = storage();
  try {
    await client.send(
      new AbortMultipartUploadCommand({ Bucket: bucket, Key: objectKey, UploadId: uploadId }),
      { abortSignal: AbortSignal.timeout(10_000) },
    );
  } catch {
    console.warn({ event: "data_export_upload_abort_failed" });
  }
}

type ArchiveHooks = {
  opened: (file: { part: number; objectKey: string; uploadId: string }) => Promise<void>;
  completed: (file: { objectKey: string; bytes: number }) => Promise<void>;
};

class ArchivePart {
  readonly zip: Zip;
  readonly etags: { ETag: string | undefined; PartNumber: number }[] = [];
  entries = 0;
  bytes = 0;
  frame = 0;
  pending: Uint8Array[] = [];
  pendingBytes = 0;
  frames: Buffer[] = [];
  error: Error | null = null;
  readonly part: number;
  readonly objectKey: string;
  readonly uploadId: string;

  constructor(part: number, objectKey: string, uploadId: string) {
    this.part = part;
    this.objectKey = objectKey;
    this.uploadId = uploadId;
    this.zip = new Zip((error, chunk) => {
      if (error) {
        this.error = error;
        return;
      }
      if (!chunk.length) return;
      this.pending.push(chunk);
      this.pendingBytes += chunk.length;
      this.bytes += chunk.length;
    });
  }
}

type ArchiveOptions = { key: Buffer; signal: AbortSignal; partBytes?: number; hooks: ArchiveHooks };

export class ExportArchive {
  private current: ArchivePart | null = null;
  private parts = 0;
  private readonly options: ArchiveOptions;

  constructor(options: ArchiveOptions) {
    this.options = options;
  }

  async addText(name: string, chunks: AsyncIterable<string> | Iterable<string>) {
    const part = await this.partFor(0);
    const entry = new ZipDeflate(name, { level: 6 });
    entry.mtime = new Date();
    part.zip.add(entry);
    let buffered = "";
    for await (const chunk of chunks) {
      buffered += chunk;
      if (buffered.length < 64 * 1024) continue;
      entry.push(Buffer.from(buffered));
      buffered = "";
      await this.flush(part);
    }
    entry.push(Buffer.from(buffered), true);
    await this.flush(part);
  }

  async addFile(name: string, bytes: Uint8Array) {
    const part = await this.partFor(bytes.length);
    const entry = new ZipPassThrough(name);
    entry.mtime = new Date();
    part.zip.add(entry);
    entry.push(bytes, true);
    await this.flush(part);
  }

  async finish() {
    if (!this.current) return;
    const part = this.current;
    part.zip.end();
    await this.flush(part, true);
    const { client, bucket } = storage();
    await client.send(new CompleteMultipartUploadCommand({
      Bucket: bucket, Key: part.objectKey, UploadId: part.uploadId, MultipartUpload: { Parts: part.etags },
    }), within(this.options.signal));
    this.current = null;
    await this.options.hooks.completed({ objectKey: part.objectKey, bytes: part.bytes });
  }

  async abort() {
    if (this.current) await abortUpload(this.current.objectKey, this.current.uploadId);
    this.current = null;
  }

  private async partFor(size: number) {
    if (this.current && this.current.entries > 0 &&
        (this.current.bytes + size > (this.options.partBytes ?? defaultPartBytes) || this.current.entries >= 60_000)) await this.finish();
    if (!this.current) {
      const { client, bucket } = storage();
      const objectKey = `data-exports/${randomUUID()}.bin`;
      const { UploadId: uploadId } = await client.send(new CreateMultipartUploadCommand({
        Bucket: bucket, Key: objectKey, ContentType: "application/octet-stream", CacheControl: "no-store",
      }), within(this.options.signal));
      if (!uploadId) throw new Error("Missing upload id");
      this.current = new ArchivePart(++this.parts, objectKey, uploadId);
      await this.options.hooks.opened({ part: this.parts, objectKey, uploadId });
    }
    this.current.entries++;
    return this.current;
  }

  private async flush(part: ArchivePart, last = false) {
    if (part.error) throw part.error;
    this.options.signal.throwIfAborted();
    if (part.pendingBytes > frameBytes) {
      let plain = Buffer.concat(part.pending);
      for (; plain.length > frameBytes; plain = plain.subarray(frameBytes)) {
        this.seal(part, plain.subarray(0, frameBytes), false);
        if (part.frames.length === framesPerUpload) await this.upload(part);
      }
      part.pending = [plain];
      part.pendingBytes = plain.length;
    }
    if (!last) return;
    this.seal(part, Buffer.concat(part.pending), true);
    await this.upload(part);
  }

  private seal(part: ArchivePart, plain: Buffer, last: boolean) {
    const cipher = createCipheriv("aes-256-gcm", this.options.key, nonce(part.part, part.frame++, last));
    part.frames.push(Buffer.concat([cipher.update(plain), cipher.final(), cipher.getAuthTag()]));
  }

  private async upload(part: ArchivePart) {
    const { client, bucket } = storage();
    const PartNumber = part.etags.length + 1;
    const { ETag } = await client.send(new UploadPartCommand({
      Bucket: bucket, Key: part.objectKey, UploadId: part.uploadId, PartNumber, Body: Buffer.concat(part.frames),
    }), within(this.options.signal));
    part.etags.push({ ETag, PartNumber });
    part.frames = [];
  }
}

export async function* readArchive(
  file: { part: number; objectKey: string; bytes: number },
  key: Buffer,
  signal: AbortSignal,
) {
  const { client, bucket } = storage();
  const frames = Math.ceil(file.bytes / frameBytes);
  for (let frame = 0; frame < frames; frame++) {
    const last = frame === frames - 1;
    const size = last ? file.bytes - frame * frameBytes : frameBytes;
    const start = frame * (frameBytes + tagBytes);
    const object = await client.send(new GetObjectCommand({
      Bucket: bucket, Key: file.objectKey, Range: `bytes=${start}-${start + size + tagBytes - 1}`,
    }), within(signal));
    const sealed = Buffer.from(await object.Body!.transformToByteArray());
    if (sealed.length !== size + tagBytes) throw new Error("Unexpected archive length");
    const decipher = createDecipheriv("aes-256-gcm", key, nonce(file.part, frame, last), { authTagLength: tagBytes });
    decipher.setAuthTag(sealed.subarray(size));
    yield Buffer.concat([decipher.update(sealed.subarray(0, size)), decipher.final()]);
  }
}
