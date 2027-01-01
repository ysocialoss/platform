import { useState } from "react";
import { postImageUrl, type PostImageMeta } from "@/lib/api";
import { imageMetaFor } from "@/lib/post-image-meta";
import { BlurhashImage } from "@/components/blurhash-image";
import { cn } from "@/lib/utils";
import { ImageCarousel } from "./image-carousel";
import { slideHeight } from "./image-carousel-size";
import { ImageViewer } from "./image-viewer";

export function PostImages({
  ids,
  images: metadata,
  compact = false,
}: {
  ids: string[];
  images?: PostImageMeta[];
  compact?: boolean;
}) {
  const [open, setOpen] = useState<number | null>(null);
  if (!ids.length) return null;
  const images = ids.map((id, index) => ({
    id,
    src: postImageUrl(id),
    alt: ids.length === 1 ? "Attached image" : `Attached image ${index + 1}`,
    meta: metadata?.find((entry) => entry.id === id) ?? imageMetaFor(id),
  }));
  const maxHeight = compact ? 160 : 384;
  const many = images.length > 1;
  const height = many ? slideHeight(images.map((image) => image.meta), maxHeight) : undefined;
  const tiles = images.map((image, index) => {
    const sized = image.meta?.width && image.meta.height ? { width: image.meta.width, height: image.meta.height } : null;
    return {
      key: image.src,
      node: (
        <button
          type="button"
          aria-label={`Open ${image.alt.toLowerCase()}`}
          data-track="media"
          onClick={(event) => {
            event.preventDefault();
            event.stopPropagation();
            setOpen(index);
          }}
          style={many ? { height } : sized ? { width: Math.min(sized.width, maxHeight * sized.width / sized.height) } : undefined}
          className={cn(
            "block min-w-0 cursor-zoom-in rounded-xl outline-none focus-visible:ring-2 focus-visible:ring-ring",
            many ? "w-full overflow-hidden bg-muted focus-visible:ring-inset" : "w-fit max-w-full",
          )}
        >
          {sized ? (
            <BlurhashImage
              src={image.src}
              alt={image.alt}
              width={sized.width}
              height={sized.height}
              blurhash={image.meta?.blurhash ?? null}
              maxHeight={maxHeight}
              fill={many}
              className="rounded-xl"
            />
          ) : (
            <img src={image.src} alt={image.alt}
              loading="lazy" decoding="async"
              className={cn("rounded-xl", many ? "size-full object-cover" : ["w-auto max-w-full object-contain", compact ? "max-h-40" : "max-h-96"])} />
          )}
        </button>
      ),
    };
  });
  return (
    <>
      <span className={cn("pointer-events-auto mt-2 block max-w-xl", !many && "grid grid-cols-[minmax(0,1fr)]")}>
        {many ? <ImageCarousel slides={tiles} /> : tiles[0].node}
      </span>
      <ImageViewer images={images} index={open} onIndexChange={setOpen} onClose={() => setOpen(null)} />
    </>
  );
}
