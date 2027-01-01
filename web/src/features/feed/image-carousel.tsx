import { useRef, useState, type PointerEvent, type ReactNode } from "react";
import { cn } from "@/lib/utils";
import { dragTarget, glide, slideIndex } from "./image-carousel-position";

function measure(scroller: HTMLElement) {
  const [first, second] = scroller.children as HTMLCollectionOf<HTMLElement>;
  return {
    step: second.offsetLeft - first.offsetLeft,
    max: scroller.scrollWidth - scroller.clientWidth,
  };
}

export function ImageCarousel({ slides }: { slides: { key: string; node: ReactNode }[] }) {
  const [current, setCurrent] = useState(0);
  const drag = useRef<{ x: number; left: number; moved: boolean; lastX: number; lastTime: number; velocity: number } | null>(null);
  const dragged = useRef(false);

  function release(event: PointerEvent<HTMLSpanElement>) {
    const start = drag.current;
    drag.current = null;
    if (!start?.moved) return;
    const scroller = event.currentTarget;
    const { step, max } = measure(scroller);
    const left = dragTarget(start.left, scroller.scrollLeft, max, step, slides.length, glide(start.velocity, event.timeStamp - start.lastTime));
    if (Math.abs(left - scroller.scrollLeft) < 1) scroller.style.scrollSnapType = "";
    else scroller.scrollTo({ left, behavior: "smooth" });
  }

  return (
    <span className="@container block w-full" role="region" aria-roledescription="carousel" aria-label="Attached images">
      <span
        data-slot="carousel-content"
        className="relative flex gap-2 pointer-coarse:snap-x pointer-coarse:snap-mandatory overflow-x-auto overscroll-x-contain [scrollbar-width:none]"
        onScroll={(event) => {
          const { step, max } = measure(event.currentTarget);
          setCurrent(slideIndex(event.currentTarget.scrollLeft, max, step, slides.length));
        }}
        onScrollEnd={(event) => {
          if (!drag.current) event.currentTarget.style.scrollSnapType = "";
        }}
        onDragStart={(event) => event.preventDefault()}
        onPointerDown={(event) => {
          dragged.current = false;
          if (event.pointerType !== "mouse" || event.button !== 0) return;
          drag.current = { x: event.clientX, left: event.currentTarget.scrollLeft, moved: false, lastX: event.clientX, lastTime: event.timeStamp, velocity: 0 };
        }}
        onPointerMove={(event) => {
          const start = drag.current;
          if (!start) return;
          const dx = event.clientX - start.x;
          if (!start.moved) {
            if (Math.abs(dx) <= 5) return;
            start.moved = dragged.current = true;
            event.currentTarget.setPointerCapture(event.pointerId);
            event.currentTarget.style.scrollSnapType = "none";
          }
          const elapsed = event.timeStamp - start.lastTime;
          if (elapsed > 0) start.velocity = (start.lastX - event.clientX) / elapsed;
          start.lastX = event.clientX;
          start.lastTime = event.timeStamp;
          event.currentTarget.scrollLeft = start.left - dx;
        }}
        onPointerUp={release}
        onPointerCancel={release}
        onClickCapture={(event) => {
          if (!dragged.current) return;
          dragged.current = false;
          event.preventDefault();
          event.stopPropagation();
        }}
      >
        {slides.map((slide, index) => (
          <span
            key={slide.key}
            role="group"
            aria-roledescription="slide"
            aria-label={`${index + 1} of ${slides.length}`}
            className="block w-[86cqw] shrink-0 snap-start"
          >
            {slide.node}
          </span>
        ))}
      </span>
      <span className="mt-2 flex justify-center gap-[5px]" aria-hidden="true">
        {slides.map((slide, index) => (
          <span
            key={slide.key}
            data-active={index === current || undefined}
            className={cn("h-[5px] rounded-full", index === current ? "w-3.5 bg-foreground/80" : "w-[5px] bg-foreground/25")}
          />
        ))}
      </span>
    </span>
  );
}
