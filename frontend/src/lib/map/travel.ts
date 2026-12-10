import type { OptionLocationDto } from "../../generated/models";

/** Great-circle distance; the same formula the server uses for `straightLineKm`. */
export function haversineKm(
  from: { latitude: number; longitude: number },
  to: { latitude: number; longitude: number }
): number {
  const rad = (deg: number) => (deg * Math.PI) / 180;
  const dLat = rad(to.latitude - from.latitude);
  const dLon = rad(to.longitude - from.longitude);
  const a =
    Math.sin(dLat / 2) ** 2 +
    Math.cos(rad(from.latitude)) *
      Math.cos(rad(to.latitude)) *
      Math.sin(dLon / 2) ** 2;
  return 2 * 6371.0088 * Math.asin(Math.sqrt(Math.min(1, a)));
}

export function formatDistance(km: number): string {
  return `${Math.round(km).toLocaleString("en")} km`;
}

/** 460 → "7 h 40 min", 45 → "45 min" */
export function formatDuration(minutes: number): string {
  const h = Math.floor(minutes / 60);
  const m = Math.round(minutes % 60);
  if (h === 0) return `${m} min`;
  return m === 0 ? `${h} h` : `${h} h ${m} min`;
}

export function hasRoute(location: OptionLocationDto): boolean {
  return (
    location.routeStatus === "OK" &&
    location.routeDurationMinutes != null &&
    location.routeDistanceKm != null
  );
}

/** Why there is no driving time, for a tooltip next to the straight-line distance. */
export function noRouteReason(location: OptionLocationDto): string {
  switch (location.routeStatus) {
    case "NO_ROUTE":
      return "No road route – ferry or flight needed";
    case "ERROR":
      return "Route service unavailable, retrying later";
    default:
      return "Driving route is being computed";
  }
}

export type DriveBand = "short" | "medium" | "long" | "far";

/** < 4 h, 4–8 h, 8–12 h, > 12 h or no road route */
export function driveBand(location: OptionLocationDto): DriveBand {
  if (!hasRoute(location)) return "far";
  const hours = location.routeDurationMinutes! / 60;
  if (hours < 4) return "short";
  if (hours < 8) return "medium";
  if (hours < 12) return "long";
  return "far";
}

export const DRIVE_BAND_COLOURS: Record<DriveBand, string> = {
  short: "#22c55e",
  medium: "#eab308",
  long: "#f97316",
  far: "#ef4444",
};

export const DRIVE_BAND_LABELS: Record<DriveBand, string> = {
  short: "< 4 h",
  medium: "4–8 h",
  long: "8–12 h",
  far: "> 12 h / no road route",
};

/** Route hours with one decimal, as the option form's travel time expects. */
export function routeHours(location: OptionLocationDto): number | null {
  if (!hasRoute(location)) return null;
  return Math.round((location.routeDurationMinutes! / 60) * 10) / 10;
}

export function countryName(code: string | undefined | null): string | null {
  if (!code) return null;
  try {
    return (
      new Intl.DisplayNames(["en"], { type: "region" }).of(
        code.toUpperCase()
      ) ?? null
    );
  } catch {
    return null;
  }
}

export function sourceLabel(source: string): string {
  switch (source) {
    case "SCRAPED":
      return "from listing";
    case "GEOCODED":
      return "searched";
    case "MANUAL_PIN":
      return "pinned";
    default:
      return source;
  }
}

/** Options without location last; then straight-line distance, then driving time. */
export function compareByDistance(
  a: { location?: OptionLocationDto },
  b: { location?: OptionLocationDto }
): number {
  if (!a.location || !b.location) {
    return (a.location ? 0 : 1) - (b.location ? 0 : 1);
  }
  const byKm = a.location.straightLineKm - b.location.straightLineKm;
  if (Math.abs(byKm) >= 1) return byKm;
  return (
    (a.location.routeDurationMinutes ?? Infinity) -
    (b.location.routeDurationMinutes ?? Infinity)
  );
}
