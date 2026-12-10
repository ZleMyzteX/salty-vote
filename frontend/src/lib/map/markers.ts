import { optionPictureUrl } from "$lib/apiHelpers";
import type { OptionLocationDto } from "../../generated/models";
import {
  DRIVE_BAND_COLOURS,
  driveBand,
  noRouteReason,
  routeText,
  straightLineText,
} from "./travel";

/** One option on the map. Popups are built from plain text, never from HTML. */
export interface MapMarker {
  id: number;
  latitude: number;
  longitude: number;
  label: string;
  colour: string;
  /** Short text inside the dot, e.g. the rank */
  badge?: string;
  popup: {
    lines: string[];
    pictureUrl?: string;
    link?: { href: string; text: string };
  };
}

/** Popup lines describing where an option is and how far it is. */
export function travelLines(
  location: OptionLocationDto,
  originName: string
): string[] {
  const lines: string[] = [];
  const place = [location.city, location.countryCode]
    .filter(Boolean)
    .join(", ");
  if (place) lines.push(`📍 ${place}`);
  lines.push(`${straightLineText(location)} from ${originName}`);
  lines.push(routeText(location) ?? `🚗 ${noRouteReason(location)}`);
  if (location.approximate) lines.push("Approximate location");
  return lines;
}

export function optionMarker(
  option: {
    id: number;
    label: string;
    location: OptionLocationDto;
    hasPicture?: boolean;
    link?: string;
  },
  originName: string
): MapMarker {
  return {
    id: option.id,
    latitude: option.location.latitude,
    longitude: option.location.longitude,
    label: option.label,
    colour: DRIVE_BAND_COLOURS[driveBand(option.location)],
    popup: {
      lines: travelLines(option.location, originName),
      pictureUrl: option.hasPicture ? optionPictureUrl(option.id) : undefined,
      link: option.link
        ? { href: option.link, text: "View listing →" }
        : undefined,
    },
  };
}
