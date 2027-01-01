const fallbackRatio = 4 / 3;
const minRatio = 0.6;
const maxRatio = 2.4;
const minHeight = 160;

export function slideHeight(
  images: readonly ({ width: number | null; height: number | null } | null | undefined)[],
  maxHeight: number,
) {
  const sized = images.find((image) => image?.width && image.height);
  const ratio = sized ? sized.width! / sized.height! : fallbackRatio;
  const clamped = Math.min(maxRatio, Math.max(minRatio, ratio));
  return `clamp(${minHeight}px, calc(86cqw / ${clamped}), ${maxHeight}px)`;
}
