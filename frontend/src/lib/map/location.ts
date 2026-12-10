import { getLocationApi, handleApiError } from "$lib/apiHelpers";
import type {
  OptionLocationDto,
  SetLocationDto,
  TravelOriginDto,
} from "../../generated/models";

/** A location chosen in the form, not saved yet (the option may not exist yet). */
export type LocationDraft = Pick<
  OptionLocationDto,
  "latitude" | "longitude" | "city" | "countryCode" | "displayName"
> & { source: OptionLocationDto["source"] };

export type LocationChange =
  | { kind: "none" }
  | { kind: "set"; dto: SetLocationDto }
  | { kind: "clear" };

export function toDraft(
  location: OptionLocationDto | undefined | null
): LocationDraft | null {
  if (!location) return null;
  const { latitude, longitude, city, countryCode, displayName, source } =
    location;
  return { latitude, longitude, city, countryCode, displayName, source };
}

/** What has to be sent to the server after the option form was submitted. */
export function locationChange(
  initial: LocationDraft | null,
  current: LocationDraft | null
): LocationChange {
  if (!current) return initial ? { kind: "clear" } : { kind: "none" };
  const same =
    initial &&
    initial.latitude === current.latitude &&
    initial.longitude === current.longitude &&
    initial.source === current.source;
  // Only user choices are sent; a scraped location the user left alone stays scraped
  if (same || current.source === "SCRAPED") return { kind: "none" };
  return {
    kind: "set",
    dto: {
      latitude: current.latitude,
      longitude: current.longitude,
      city: current.city,
      countryCode: current.countryCode,
      displayName: current.displayName,
      source: current.source,
    },
  };
}

export async function saveLocationChange(
  voteId: number,
  optionId: number,
  change: LocationChange
): Promise<void> {
  const api = getLocationApi();
  if (change.kind === "set") {
    await api.setOptionLocation({
      voteId,
      optionId,
      setLocationDto: change.dto,
    });
  } else if (change.kind === "clear") {
    await api.deleteOptionLocation({ voteId, optionId });
  }
}

/**
 * Saves the location after the option itself was saved. Returns an error message instead of throwing:
 * the option is stored either way, and a retry of the whole form would create it twice.
 */
export async function trySaveLocationChange(
  voteId: number,
  optionId: number,
  change: LocationChange
): Promise<string | null> {
  try {
    await saveLocationChange(voteId, optionId, change);
    return null;
  } catch (err) {
    return `The option was saved, but its location was not: ${await handleApiError(
      err
    )}`;
  }
}

let originRequest: Promise<TravelOriginDto> | null = null;

/** The configured origin (Vienna by default); fetched once per page load. */
export function travelOrigin(): Promise<TravelOriginDto> {
  originRequest ??= getLocationApi()
    .getTravelOrigin()
    .catch((err) => {
      originRequest = null;
      throw err;
    });
  return originRequest;
}
