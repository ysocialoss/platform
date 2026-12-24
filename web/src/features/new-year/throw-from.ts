/** Throws confetti from the middle of an element. The drawing code is only loaded when it's needed. */
export function throwConfettiFrom(element: Element, size: "like" | "midnight") {
  const box = element.getBoundingClientRect();
  void import("./confetti")
    .then(({ throwConfetti }) =>
      throwConfetti(box.left + box.width / 2, box.top + box.height / 2, size),
    )
    .catch(() => undefined);
}
