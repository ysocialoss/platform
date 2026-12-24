// The confetti of the New Year's Eve wordmark, in its colors and shapes.
export const ink = {
  green: "#16DB65",
  forest: "#0F6B39",
  gold: "#F5C451",
  amber: "#D99A1E",
  coral: "#FF6F61",
  brick: "#D9534A",
  pink: "#FF9DB0",
  snow: "#F4FBF5",
  mist: "#CFE5D6",
  spark: "#FFE08A",
};

type Draw = (c: CanvasRenderingContext2D) => void;
// Ribbons are the wordmark's own paths, moved to the middle.
const ribbon = (cx: number, cy: number, parts: [string, string][]): Draw => {
  const paths = parts.map(([d, fill]) => [new Path2D(d), fill] as const);
  return (c) => {
    c.translate(-cx, -cy);
    for (const [path, fill] of paths) {
      c.fillStyle = fill;
      c.fill(path);
    }
  };
};
const block =
  (a: string, b: string): Draw =>
  (c) => {
    c.fillStyle = a;
    c.fillRect(-7.5, -5, 8, 10);
    c.fillStyle = b;
    c.fillRect(0, -5, 7.5, 10);
  };
const triangle =
  (a: string): Draw =>
  (c) => {
    c.beginPath();
    c.moveTo(-5, 4);
    c.lineTo(0, -5);
    c.lineTo(5.5, 4);
    c.closePath();
    c.fillStyle = c.strokeStyle = a;
    c.lineWidth = 0.8;
    c.lineJoin = "round";
    c.fill();
    c.stroke();
  };
const squiggle =
  (a: string): Draw =>
  (c) => {
    c.beginPath();
    c.moveTo(-9, 0);
    for (const x of [-6, 0, 6])
      c.bezierCurveTo(x - 2, x % 12 ? -5 : 5, x + 1, x % 12 ? -5 : 5, x + 3, 0);
    c.strokeStyle = a;
    c.lineWidth = 1.5;
    c.lineCap = "round";
    c.stroke();
  };
const dot =
  (a: string, r = 3): Draw =>
  (c) => {
    c.beginPath();
    c.arc(0, 0, r, 0, 7);
    c.fillStyle = a;
    c.fill();
  };
const ring =
  (a: string): Draw =>
  (c) => {
    c.beginPath();
    c.arc(0, 0, 3.4, 0, 7);
    c.strokeStyle = a;
    c.lineWidth = 1.1;
    c.stroke();
  };
export const star = (
  c: CanvasRenderingContext2D,
  x: number,
  y: number,
  r: number,
  fill: string,
) => {
  const k = r * 0.2;
  c.beginPath();
  c.moveTo(x, y - r);
  c.quadraticCurveTo(x + k * 0.6, y - k * 0.6, x + r, y);
  c.quadraticCurveTo(x + k * 0.6, y + k * 0.6, x, y + r);
  c.quadraticCurveTo(x - k * 0.6, y + k * 0.6, x - r, y);
  c.quadraticCurveTo(x - k * 0.6, y - k * 0.6, x, y - r);
  c.fillStyle = fill;
  c.fill();
};
const sparkle: Draw = (c) => star(c, 0, 0, 7.5, ink.spark);

const kinds: Draw[] = [
  ribbon(354, 98, [
    [
      "M336.317 111.129C336.817 98.8144 342.763 94.1216 349.131 99.3136L349.719 105.094C344.105 101.577 341.509 104.761 341.177 112.97L336.317 111.129Z",
      ink.coral,
    ],
    [
      "M349.131 99.3137C355.499 104.506 359.604 104.672 362.2 101.488L362.788 107.268C358.517 111.207 353.657 109.365 349.719 105.094L349.131 99.3137Z",
      ink.brick,
    ],
    [
      "M362.2 101.488C364.041 96.6288 363.62 86.744 371.075 85.4016L371.663 91.1816C365.883 91.7696 367.059 103.33 362.788 107.268L362.2 101.488Z",
      ink.coral,
    ],
  ]),
  block(ink.gold, ink.amber),
  triangle(ink.green),
  dot(ink.coral),
  sparkle,
  squiggle(ink.gold),
  block(ink.pink, ink.coral),
  ribbon(414, 78, [
    [
      "M409.63 93.3105C403.604 85.5071 404.835 79.5733 411.407 79.4805L414.74 82.7204C409.491 83.4518 409.538 86.738 413.555 91.9403L409.63 93.3105Z",
      ink.green,
    ],
    [
      "M411.407 79.4804C417.98 79.3877 420.581 77.3788 420.534 74.0926L423.867 77.3324C423.275 81.9424 419.35 83.3126 414.74 82.7203L411.407 79.4804Z",
      ink.forest,
    ],
    [
      "M420.534 74.0926C419.164 70.1677 413.823 64.3267 417.701 59.6704L421.034 62.9102C417.794 66.2428 424.459 72.7224 423.867 77.3324L420.534 74.0926Z",
      ink.green,
    ],
  ]),
  triangle(ink.pink),
  ring(ink.gold),
  dot(ink.green, 2.4),
  block(ink.green, ink.forest),
  ribbon(455, 126, [
    [
      "M435.036 131.446C438.706 119.68 445.664 116.686 450.471 123.349L449.543 129.085C445.031 124.235 441.7 126.638 439.253 134.482L435.036 131.446Z",
      ink.gold,
    ],
    [
      "M450.471 123.349C455.279 130.013 459.2 131.236 462.532 128.832L461.604 134.567C456.459 137.266 452.242 134.23 449.543 129.085L450.471 123.349Z",
      ink.amber,
    ],
    [
      "M462.532 128.832C465.569 124.615 467.72 114.958 475.268 115.591L474.34 121.326C468.605 120.398 466.749 131.869 461.604 134.567L462.532 128.832Z",
      ink.gold,
    ],
  ]),
  dot(ink.gold, 2.6),
  squiggle(ink.green),
  triangle(ink.gold),
  block(ink.snow, ink.mist),
  ring(ink.pink),
  sparkle,
  block(ink.coral, ink.brick),
  ribbon(437, 179, [
    [
      "M439.186 165.623C445.571 169.821 446.166 174.479 441.374 176.206L438.114 174.672C441.776 172.812 440.912 170.416 436.656 167.617L439.186 165.623Z",
      ink.pink,
    ],
    [
      "M441.373 176.206C436.581 177.932 435.182 180.06 436.045 182.457L432.785 180.923C432.056 177.396 434.586 175.402 438.114 174.672L441.373 176.206Z",
      ink.coral,
    ],
    [
      "M436.045 182.457C438.039 184.987 443.427 187.919 441.76 192.31L438.5 190.777C440.033 187.517 433.514 184.451 432.785 180.923L436.045 182.457Z",
      ink.pink,
    ],
  ]),
  dot(ink.pink, 3.4),
  triangle(ink.coral),
];
export const drawConfettiPiece = (
  c: CanvasRenderingContext2D,
  index: number,
  x: number,
  y: number,
  scale: number,
  turn: number,
  flip = 1,
) => {
  c.save();
  c.translate(x, y);
  c.rotate(turn);
  c.scale(scale, scale * flip);
  kinds[index % kinds.length](c);
  c.restore();
};

export const confettiKinds = kinds.length;
