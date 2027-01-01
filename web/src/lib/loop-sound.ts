const GESTURES = ["pointerup", "touchend", "keydown", "click"] as const;

type GestureTarget = Pick<EventTarget, "addEventListener" | "removeEventListener">;

function prefetch(url: string) {
  if (typeof document === "undefined") return;
  const link = document.createElement("link");
  link.rel = "prefetch";
  link.href = url;
  document.head.append(link);
}

export function createLoopSound(url: string, createContext: () => AudioContext | null) {
  let context: AudioContext | null = null;
  let buffer: Promise<AudioBuffer | null> | null = null;
  let source: AudioBufferSourceNode | null = null;
  let startedAt = 0;
  let wanted = 0;

  const audioContext = () => (context ??= createContext());

  function load(ctx: AudioContext) {
    buffer ??= fetch(url)
      .then((response) => {
        if (!response.ok) throw new Error(`${response.status}`);
        return response.arrayBuffer();
      })
      .then((data) => ctx.decodeAudioData(data))
      .catch(() => {
        buffer = null;
        return null;
      });
    return buffer;
  }

  function stop() {
    wanted++;
    source?.stop();
    source?.disconnect();
    source = null;
  }

  return {
    unlock(target: GestureTarget | undefined = typeof document === "undefined" ? undefined : document) {
      if (!target) return () => undefined;
      const remove = () => {
        for (const name of GESTURES) target.removeEventListener(name, resume, true);
      };
      function resume() {
        const ctx = audioContext();
        if (!ctx) return;
        void ctx.resume().then(remove, () => undefined);
      }
      for (const name of GESTURES) target.addEventListener(name, resume, true);
      prefetch(url);
      return remove;
    },
    start(volume: number) {
      stop();
      const ctx = audioContext();
      if (!ctx) return;
      const ticket = wanted;
      void ctx.resume().catch(() => undefined);
      void load(ctx).then((data) => {
        if (!data || ticket !== wanted) return;
        const gain = ctx.createGain();
        gain.gain.value = volume;
        source = ctx.createBufferSource();
        source.buffer = data;
        source.loop = true;
        source.connect(gain).connect(ctx.destination);
        startedAt = ctx.currentTime;
        source.start();
      });
    },
    stop,
    elapsed: () => (source && context?.state === "running" ? context.currentTime - startedAt : 0),
  };
}
