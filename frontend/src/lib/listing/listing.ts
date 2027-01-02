import { optionPictureUrl } from "$lib/apiHelpers";
import type { SavedPicture } from "$lib/coverPicture";
import type { LightboxPicture } from "$lib/ui/pictureViewer.svelte";
import type {
  AirbnbExternalDataDto,
  AirbnbVoteOptionEnrichedDto,
} from "../../generated/models";

/** What the listing components need of an option. */
export type Listing = Pick<
  AirbnbVoteOptionEnrichedDto,
  | "id"
  | "label"
  | "externalData"
  | "data"
  | "availability"
  | "uploadedPictureVersion"
>;

export function listingUrl(option: Listing): string | undefined {
  return option.externalData?.sourceUrl || option.data?.airbnbLink || undefined;
}

/** The picture to show for an option, an uploaded one first; null if there is none */
export function savedPicture(
  option: Pick<Listing, "id" | "externalData" | "uploadedPictureVersion">
): SavedPicture | null {
  const version = option.uploadedPictureVersion;
  if (version != null) {
    return { url: optionPictureUrl(option.id, version), own: true };
  }
  return option.externalData?.hasPictureDownloaded
    ? { url: optionPictureUrl(option.id), own: false }
    : null;
}

export function ratingText(
  data: AirbnbExternalDataDto | undefined | null
): string {
  const parts: string[] = [];
  if (data?.starRating) parts.push(data.starRating.toFixed(2));
  if (data?.reviewCount) {
    parts.push(
      `${data.reviewCount} ${data.reviewCount === 1 ? "review" : "reviews"}`
    );
  }
  return parts.join(" · ") || "No reviews yet";
}

/** The pictures of these options in their displayed order, for browsing in the viewer. */
export function listingPictures(options: Listing[]): LightboxPicture[] {
  return options.flatMap((option) => {
    const picture = savedPicture(option);
    if (!picture) return [];
    return {
      id: option.id,
      src: picture.url,
      title: option.label,
      // Without fetched data, nothing is known about reviews
      detail: option.externalData ? ratingText(option.externalData) : "",
    };
  });
}
