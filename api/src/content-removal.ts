import { and, asc, eq, inArray, isNull } from "drizzle-orm";
import { db } from "./db/index.ts";
import { dmMessages, postReposts, posts } from "./db/schema.ts";
import { eraseDmMessage } from "./dm-removal.ts";
import { activeMemberIds } from "./dm-members.ts";
import { MAX_CHANGED_IDS, publishLiveChange } from "./live-events.ts";
import { removePost } from "./post-removal.ts";
import { flushMediaDeletions } from "./storage/media-lifecycle.ts";

const batchSize = 50;

// Works in small transactions and can be repeated, so an interrupted run is finished by starting it again.
export async function removeSentContent(userId: string) {
  const removed = { posts: 0, messages: 0, reposts: 0 };
  for (;;) {
    const keys: string[] = [];
    const count = await db.transaction(async (tx) => {
      const batch = await tx.select({ id: posts.id }).from(posts)
        .where(eq(posts.authorId, userId)).orderBy(asc(posts.id)).limit(batchSize);
      for (const { id } of batch) {
        const post = await removePost(tx, id, { keepReplies: true });
        if (post?.voice) keys.push(post.voice.key);
      }
      return batch.length;
    });
    for (const key of keys) await flushMediaDeletions(key);
    removed.posts += count;
    if (count < batchSize) break;
  }
  for (;;) {
    const count = await db.transaction(async (tx) => {
      const batch = await tx.select({ id: dmMessages.id, conversationId: dmMessages.conversationId }).from(dmMessages)
        .where(and(eq(dmMessages.senderId, userId), eq(dmMessages.kind, "user"), isNull(dmMessages.deletedAt)))
        .orderBy(asc(dmMessages.conversationId), asc(dmMessages.id)).limit(batchSize);
      const members = new Map<string, string[]>();
      for (const { id, conversationId } of batch) {
        const ids = members.get(conversationId) ?? await activeMemberIds(tx, conversationId);
        members.set(conversationId, ids);
        await eraseDmMessage(tx, conversationId, id, ids, userId);
      }
      return batch.length;
    });
    removed.messages += count;
    if (count < batchSize) break;
  }
  for (;;) {
    const count = await db.transaction(async (tx) => {
      const batch = await tx.select({ postId: postReposts.postId }).from(postReposts)
        .where(eq(postReposts.userId, userId)).limit(MAX_CHANGED_IDS);
      const ids = batch.map(({ postId }) => postId);
      if (!ids.length) return 0;
      await tx.delete(postReposts).where(and(eq(postReposts.userId, userId), inArray(postReposts.postId, ids)));
      await publishLiveChange(tx, ids);
      return ids.length;
    });
    removed.reposts += count;
    if (count < MAX_CHANGED_IDS) break;
  }
  return removed;
}
