import { getLocationApi, handleApiError } from "$lib/apiHelpers";
import type {
  OptionLocationDto,
  SetLocationDto,
  TravelOriginDto,
} from "../../generated/models";

/** A location chosen in the form, not saved yet (the option may not exist yet). */
export type LocationDraft = SetLocationDto;

export type LocationChange =
  | { kind: "none" }
  | { kind: "set"; dto: SetLocationDto }
  | { kind: "clear" };

/** Wide enough to show the map without asking for it; matches Tailwind's `lg`. */
export const DESKTOP_QUERY = "(min-width: 1024px)";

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
  return { kind: "set", dto: current };
}

/**
 * Saves the location after the option itself was saved, and alerts instead of throwing: the option is
 * stored either way, and a retry of the whole form would create it twice. Returns whether anything changed.
 */
export async function saveOptionLocation(
  voteId: number,
  optionId: number,
  previous: OptionLocationDto | undefined | null,
  current: LocationDraft | null
): Promise<boolean> {
  const change = locationChange(toDraft(previous), current);
  if (change.kind === "none") return false;
  try {
    const api = getLocationApi();
    if (change.kind === "set") {
      await api.setOptionLocation({
        voteId,
        optionId,
        setLocationDto: change.dto,
      });
    } else {
      await api.deleteOptionLocation({ voteId, optionId });
    }
  } catch (err) {
    alert(
      `The option was saved, but its location was not: ${await handleApiError(
        err
      )}`
    );
  }
  return true;
}

/**
 * The driving route is computed in the background. The returned function re-fetches the options a few
 * times until no route is pending; calling it again restarts the single polling chain.
 */
export function routePoller(
  refresh: () => Promise<{ location?: OptionLocationDto }[] | undefined>
): () => void {
  let timer: ReturnType<typeof setTimeout> | undefined;
  const poll = (attempt: number) => {
    clearTimeout(timer);
    timer = setTimeout(async () => {
      const options = await refresh().catch(() => undefined);
      const pending = options?.some(
        (o) => o.location && !o.location.routeStatus
      );
      if (pending && attempt < 4) poll(attempt + 1);
    }, 4000);
  };
  return () => poll(1);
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
