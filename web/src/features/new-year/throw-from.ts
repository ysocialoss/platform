export function throwConfettiFrom(element: Element, size: "like" | "midnight") {
  const box = element.getBoundingClientRect();
  void import("./confetti")
    .then(({ throwConfetti }) =>
      throwConfetti(box.left + box.width / 2, box.top + box.height / 2, size),
    )
    .catch(() => undefined);
}
