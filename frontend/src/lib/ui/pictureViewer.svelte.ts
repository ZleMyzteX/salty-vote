/** A picture that can be shown full size. */
export interface LightboxPicture {
  id: number;
  src: string;
  title: string;
  /** Small line below the title, e.g. the rating */
  detail?: string;
}

/**
 * One viewer for the whole app, rendered by the layout. Pages only say what to show, so the viewer never sits
 * inside a card, where a transform or backdrop filter would trap it and its clicks would reach the card.
 */
export const lightbox = $state<{ pictures: LightboxPicture[]; index: number }>({
  pictures: [],
  index: -1,
});

/** Opens the picture with this id; the others can be reached with previous and next. */
export function openLightbox(pictures: LightboxPicture[], id: number) {
  lightbox.pictures = pictures;
  lightbox.index = pictures.findIndex((picture) => picture.id === id);
}

export function closeLightbox() {
  lightbox.index = -1;
}
