const dragThreshold = 40;
const glideTime = 200;
const restTime = 80;

export function glide(velocity: number, idle: number) {
  return idle > restTime ? 0 : velocity * glideTime;
}

export function slideIndex(scrollLeft: number, maxScroll: number, step: number, count: number) {
  if (maxScroll > 0 && scrollLeft >= maxScroll - 1) return count - 1;
  if (step <= 0) return 0;
  return Math.min(count - 1, Math.max(0, Math.round(scrollLeft / step)));
}

export function dragTarget(startLeft: number, endLeft: number, maxScroll: number, step: number, count: number, carry = 0) {
  const from = slideIndex(startLeft, maxScroll, step, count);
  const to = slideIndex(endLeft + carry, maxScroll, step, count);
  const moved = endLeft - startLeft;
  const index = to === from && Math.abs(moved) > dragThreshold
    ? Math.min(count - 1, Math.max(0, from + Math.sign(moved)))
    : to;
  return Math.min(maxScroll, index * step);
}
