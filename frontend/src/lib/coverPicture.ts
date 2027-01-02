/**
 * Cover pictures that users choose or paste for an option.
 *
 * No `$lib` imports: the tests run directly in Node.
 */

/** What saving the form does with the uploaded picture */
export type PictureDraft =
  | { kind: "keep" }
  | { kind: "set"; picture: Blob }
  | { kind: "remove" };

/** The picture an option shows now; `own` if it was uploaded and not fetched from the listing */
export interface SavedPicture {
  url: string;
  own: boolean;
}

// Enough for the full-size view, and a fraction of what phones produce
const MAX_SIDE = 1600;
const QUALITY = 0.85;

/** Scales down to the longest side, never up. */
export function fitWithin(
  width: number,
  height: number,
  maxSide = MAX_SIDE
): { width: number; height: number } {
  const scale = Math.min(1, maxSide / Math.max(width, height));
  return {
    width: Math.max(1, Math.round(width * scale)),
    height: Math.max(1, Math.round(height * scale)),
  };
}

/** The first picture among pasted files, or null */
export function firstPicture<T extends { type: string }>(
  files: Iterable<T>
): T | null {
  for (const file of files) if (file.type.startsWith("image/")) return file;
  return null;
}

/**
 * A JPEG small enough to upload. Drawing it anew also drops what cameras add, such as the place it was taken.
 * Throws if the browser cannot read the file as a picture.
 */
export async function shrinkPicture(file: Blob): Promise<Blob> {
  const bitmap = await createImageBitmap(file);
  try {
    const { width, height } = fitWithin(bitmap.width, bitmap.height);
    const canvas = document.createElement("canvas");
    canvas.width = width;
    canvas.height = height;
    const context = canvas.getContext("2d")!;
    // JPEG has no transparency, which would turn black
    context.fillStyle = "white";
    context.fillRect(0, 0, width, height);
    context.drawImage(bitmap, 0, 0, width, height);
    return await new Promise((resolve, reject) =>
      canvas.toBlob(
        (blob) => (blob ? resolve(blob) : reject(new Error("No picture"))),
        "image/jpeg",
        QUALITY
      )
    );
  } finally {
    bitmap.close();
  }
}
