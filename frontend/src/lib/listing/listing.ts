import { optionPictureUrl } from "$lib/apiHelpers";
import type { LightboxPicture } from "$lib/ui/pictureViewer.svelte";
import type {
  AirbnbExternalDataDto,
  AirbnbVoteOptionEnrichedDto,
} from "../../generated/models";

/** What the listing components need of an option. */
export type Listing = Pick<
  AirbnbVoteOptionEnrichedDto,
  "id" | "label" | "externalData" | "data" | "availability"
>;

export function listingUrl(option: Listing): string | undefined {
  return option.externalData?.sourceUrl || option.data?.airbnbLink || undefined;
}

export function platformName(url: string | undefined): string {
  return url?.toLowerCase().includes("novasol") ? "Novasol" : "Airbnb";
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
  return options
    .filter((option) => option.externalData?.hasPictureDownloaded)
    .map((option) => ({
      id: option.id,
      src: optionPictureUrl(option.id),
      title: option.label,
      detail: ratingText(option.externalData),
    }));
}
