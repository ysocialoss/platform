export function unreadAbove(
  seen: string,
  order: string[],
  unread: ReadonlySet<string>,
): ReadonlySet<string> {
  const index = order.indexOf(seen);
  if (index === -1) return unread;
  const left = order.slice(0, index).filter((id) => unread.has(id));
  return left.length === unread.size ? unread : new Set(left);
}

export function createUnreadPosts() {
  let ids: ReadonlySet<string> = new Set();
  const listeners = new Set<() => void>();
  const set = (next: ReadonlySet<string>) => {
    if (next === ids || (!next.size && !ids.size)) return;
    ids = next;
    listeners.forEach((listener) => listener());
  };
  return {
    get: () => ids,
    subscribe: (listener: () => void) => {
      listeners.add(listener);
      return () => void listeners.delete(listener);
    },
    add: (added: string[]) => set(new Set([...added, ...ids])),
    seen: (id: string, order: string[]) => set(unreadAbove(id, order, ids)),
    clear: () => set(new Set()),
  };
}
export type UnreadPosts = ReturnType<typeof createUnreadPosts>;
