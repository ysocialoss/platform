// Writes tests/web-vectors.json with the web client's own encryption code, so the desktop port is
// tested against it. `node tests/web-vectors.ts` regenerates; `node tests/web-vectors.ts check <file>`
// opens what the desktop tests wrote to YSOCIAL_VECTORS_OUT.
import { readFileSync, writeFileSync } from "node:fs";
import * as dm from "../../web/src/features/dms/dm-crypto.ts";
import { decryptFile, encryptFile, fileBinding } from "../../web/src/features/dms/dm-files.ts";

const [conversationId, messageId, attachmentId] = ["11111111-1111-4111-8111-111111111111", "22222222-2222-4222-8222-222222222222", "33333333-3333-4333-8333-333333333333"];
const publicKeys = ({ id, userId, encryptionKey, signingKey, proof }: dm.Registration) => ({ id, userId, encryptionKey, signingKey, proof });
const text = "Grüße \"quoted\" \\ 👋🏽\n\u2028line";

if (process.argv[2] === "check") {
  const file = JSON.parse(readFileSync(process.argv[3]!, "utf8"));
  const recipient = await dm.importRecovery(file.recipient);
  const directory = await dm.verifyDirectory(file.sender.userId, file.directory);
  if (directory?.active.length !== 1) throw new Error("directory");
  const plain = await dm.decryptMessage(conversationId, recipient, file.sender, file.message);
  if (plain !== text) throw new Error(plain);
  const data = new Uint8Array(Buffer.from(file.file.data, "base64"));
  const blob = await decryptFile(data, file.file.key, file.file.iv, "text/plain", fileBinding(conversationId, attachmentId));
  if (await blob.text() !== text) throw new Error("file");
  console.log("The web client opened everything the desktop client wrote.");
} else {
  const [root, second, peer] = await Promise.all(["alice", "alice", "bob"].map((user) => dm.generateDevice(user, true)));
  const wire = (device: dm.Registration, extra = {}) => ({
    ...publicKeys(device), root: false, generation: 1, approvedBy: null, approval: null, revokedAt: null, revokedBy: null, revocation: null, ...extra,
  });
  const directory = [
    wire(root!, { root: true }),
    wire(second!, { approvedBy: root!.id, approval: await dm.signApproval(root!, second!), revokedAt: "2026-01-01T00:00:00Z", revokedBy: root!.id, revocation: await dm.signRevocation(root!, second!.id) }),
  ];
  const encrypted = await dm.encryptMessage(conversationId, messageId, root!, [root!, peer!], text);
  const { envelopes, ...message } = encrypted;
  const file = await encryptFile(new Blob([text]), fileBinding(conversationId, attachmentId));
  const data = file.data instanceof Blob ? await file.data.arrayBuffer() : file.data;
  writeFileSync(new URL("web-vectors.json", import.meta.url), JSON.stringify({
    text, conversationId, attachmentId, peer: await dm.exportRecovery(peer!), directory,
    fingerprint: await dm.fingerprint(root!), pairing: await dm.pairingCode(root!, second!),
    message: { ...message, senderId: "alice", sequence: "1", createdAt: "2026-01-01T00:00:00Z", envelope: envelopes[peer!.id] },
    file: { key: file.key, iv: file.iv, data: Buffer.from(data as ArrayBuffer).toString("base64") },
    binding: await dm.envelopeBinding([{ messageId: "a", envelope: "b" }, { messageId: "c", envelope: "d" }]),
  }, null, 2) + "\n");
}
