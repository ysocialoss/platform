/** A rounded rectangle whose outline starts at its top left and runs clockwise. */
export type FuseShape = {
  x: number;
  y: number;
  w: number;
  h: number;
  r: number;
};

export const fuseLength = ({ w, h, r }: FuseShape) =>
  2 * (w + h - 4 * r) + 2 * Math.PI * r;

export const fusePath = ({ x, y, w, h, r }: FuseShape) =>
  `M${x + r} ${y}h${w - 2 * r}a${r} ${r} 0 0 1 ${r} ${r}v${h - 2 * r}a${r} ${r} 0 0 1 ${-r} ${r}h${2 * r - w}a${r} ${r} 0 0 1 ${-r} ${-r}v${2 * r - h}a${r} ${r} 0 0 1 ${r} ${-r}Z`;

/** The point `along` pixels into the outline. */
export function fusePoint(
  { x, y, w, h, r }: FuseShape,
  along: number,
): [number, number] {
  const side = w - 2 * r;
  const tall = h - 2 * r;
  const bend = (Math.PI / 2) * r;
  const corner = (
    cx: number,
    cy: number,
    from: number,
    k: number,
  ): [number, number] => {
    const angle = from + (r ? k / r : 0);
    return [cx + Math.cos(angle) * r, cy + Math.sin(angle) * r];
  };
  const parts: [number, (k: number) => [number, number]][] = [
    [side, (k) => [x + r + k, y]],
    [bend, (k) => corner(x + w - r, y + r, -Math.PI / 2, k)],
    [tall, (k) => [x + w, y + r + k]],
    [bend, (k) => corner(x + w - r, y + h - r, 0, k)],
    [side, (k) => [x + w - r - k, y + h]],
    [bend, (k) => corner(x + r, y + h - r, Math.PI / 2, k)],
    [tall, (k) => [x, y + h - r - k]],
    [bend, (k) => corner(x + r, y + r, Math.PI, k)],
  ];
  let left = Math.max(0, along);
  for (const [length, at] of parts) {
    if (left <= length) return at(left);
    left -= length;
  }
  return [x + r, y];
}
