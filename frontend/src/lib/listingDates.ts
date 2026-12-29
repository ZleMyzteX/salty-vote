/**
 * Stay dates in listing links, and their comparison with a vote's vacation dates.
 * Days are ISO strings ("2027-07-03"), so no time zone can shift them.
 *
 * No `$lib` imports: the tests run directly in Node.
 */

/** A valid stay: both are real calendar days and check-out is after check-in. */
export interface StayDates {
  checkIn: string;
  checkOut: string;
}

interface DateSite {
  matches: (host: string) => boolean;
  checkIn: string;
  checkOut: string;
  /** The listing a path leads to, null for all other pages such as a search */
  listing: (url: URL) => string | null;
  /** The parameters with the numbers of guests, which the price depends on */
  guests: string[];
}

// Keep in sync with AirbnbUrl in the backend
const AIRBNB_HOST =
  /^(?:[a-z0-9-]+\.)?airbnb\.(?:com|cat|[a-z]{2}|com?\.[a-z]{2})$/;
const AIRBNB_ROOM = /^\/(?:[a-z-]+\/)?rooms\/(?:plus\/|luxury\/)?(\d+)\/?$/;
const AIRBNB_SHARE_LINK = /^\/[lh]\/[^/]+\/?$/;

/** The websites whose links carry dates; a new one is one more entry. */
const SITES: DateSite[] = [
  {
    matches: (host) => AIRBNB_HOST.test(host),
    checkIn: "check_in",
    checkOut: "check_out",
    // A room is the same on every country domain; only the website knows where a share link leads
    listing: ({ hostname, pathname }) =>
      AIRBNB_ROOM.exec(pathname)?.[1] ??
      (AIRBNB_SHARE_LINK.test(pathname) ? hostname + pathname : null),
    guests: ["adults", "children", "infants", "pets"],
  },
];

const MONTHS = [
  "Jan",
  "Feb",
  "Mar",
  "Apr",
  "May",
  "Jun",
  "Jul",
  "Aug",
  "Sep",
  "Oct",
  "Nov",
  "Dec",
];

/**
 * The day as the API client wants it: a Date at UTC midnight.
 * Null if it is missing or not a real calendar day (2027-02-30).
 */
export function isoToDate(iso: string | null | undefined): Date | null {
  if (!iso || !/^\d{4}-\d{2}-\d{2}$/.test(iso)) return null;
  const date = new Date(`${iso}T00:00:00Z`);
  // JS rolls 30 Feb over to 2 March instead of rejecting it
  return dateToIso(date) === iso ? date : null;
}

/** The day of a Date from the API client, which is at UTC midnight. */
export function dateToIso(date: Date | null | undefined): string | null {
  if (!date || Number.isNaN(date.getTime())) return null;
  return date.toISOString().slice(0, 10);
}

/** Both days as a stay, or null if one is missing or invalid or they are not in order. */
export function toStayDates(
  checkIn: string | null | undefined,
  checkOut: string | null | undefined
): StayDates | null {
  if (!checkIn || !checkOut) return null;
  if (!isoToDate(checkIn) || !isoToDate(checkOut)) return null;
  // ISO days sort chronologically
  return checkOut > checkIn ? { checkIn, checkOut } : null;
}

/** Why the two vacation date inputs cannot be saved, or null if they can. Both empty is fine. */
export function vacationDatesError(
  start: string | null | undefined,
  end: string | null | undefined
): string | null {
  if (!start && !end) return null;
  if (!start || !end) {
    return "Enter both the start and the end of the vacation, or leave both empty";
  }
  if (!isoToDate(start) || !isoToDate(end)) {
    return "The vacation dates are not valid";
  }
  return toStayDates(start, end)
    ? null
    : "The end of the vacation must be after its start";
}

export function sameDates(a: StayDates, b: StayDates): boolean {
  return a.checkIn === b.checkIn && a.checkOut === b.checkOut;
}

/** "3–10 Jul 2027", "28 Jul – 4 Aug 2027" or "28 Dec 2027 – 4 Jan 2028" */
export function formatDateRange({ checkIn, checkOut }: StayDates): string {
  const [startYear, startMonth, startDay] = checkIn.split("-").map(Number);
  const [endYear, endMonth, endDay] = checkOut.split("-").map(Number);
  const end = `${endDay} ${MONTHS[endMonth - 1]} ${endYear}`;
  const start = `${startDay} ${MONTHS[startMonth - 1]}`;

  if (startYear !== endYear) return `${start} ${startYear} – ${end}`;
  return startMonth === endMonth ? `${startDay}–${end}` : `${start} – ${end}`;
}

function parseLink(url: string): { site: DateSite; url: URL } | null {
  const trimmed = url.trim();
  // The URL class also accepts "https:airbnb.com", which the backend does not
  if (!/^https?:\/\//i.test(trimmed)) return null;
  try {
    const parsed = new URL(trimmed);
    const site = SITES.find((it) => it.matches(parsed.hostname));
    return site ? { site, url: parsed } : null;
  } catch {
    return null;
  }
}

/** The dates in a listing link, or null if they are missing or invalid or the site is unknown. */
export function linkDates(url: string): StayDates | null {
  const link = parseLink(url);
  if (!link) return null;
  const params = link.url.searchParams;
  return toStayDates(
    params.get(link.site.checkIn),
    params.get(link.site.checkOut)
  );
}

/**
 * Listing, dates and guests of a link as one key: links with the same key have the same availability and price.
 * Null if there is nothing to check instantly: unknown site, no listing, or no dates.
 */
export function checkTarget(url: string): string | null {
  const link = parseLink(url);
  const dates = linkDates(url);
  const listing = link?.site.listing(link.url);
  if (!link || !dates || !listing) return null;

  const guests = link.site.guests.map((name) => {
    const value = link.url.searchParams.get(name) ?? "";
    // Missing, invalid and zero mean the same
    return /^\d+$/.test(value) ? Number(value) : 0;
  });
  return [listing, dates.checkIn, dates.checkOut, ...guests].join(" ");
}

/**
 * The link with these dates instead of its own. Links of unknown sites are returned unchanged.
 * Edits the text, because URLSearchParams would re-encode all the other parameters.
 */
export function withDates(url: string, dates: StayDates): string {
  const link = parseLink(url);
  const parts = /^([^?#]*)(?:\?([^#]*))?(#.*)?$/.exec(url.trim());
  if (!link || !parts) return url;

  const [, base, query = "", hash = ""] = parts;
  const missing = new Map([
    [link.site.checkIn, dates.checkIn],
    [link.site.checkOut, dates.checkOut],
  ]);
  const dateParams = new Set(missing.keys());

  const segments = (query ? query.split("&") : []).flatMap((segment) => {
    const [name] = new URLSearchParams(`?${segment}`).keys();
    if (name === undefined || !dateParams.has(name)) return [segment];
    const value = missing.get(name);
    missing.delete(name);
    // Without a value it is a repetition of a date that is already set
    return value === undefined ? [] : [`${name}=${value}`];
  });
  missing.forEach((value, name) => segments.push(`${name}=${value}`));

  return `${base}?${segments.join("&")}${hash}`;
}

/** How a link's dates relate to the vacation dates. */
export type LinkDatesComparison =
  /** Empty or unparsable link, or a site whose links carry no known dates */
  | { kind: "unsupported" }
  | { kind: "same"; link: StayDates; vacation: StayDates }
  | { kind: "different"; link: StayDates; vacation: StayDates }
  | { kind: "onlyVacation"; vacation: StayDates }
  | { kind: "onlyLink"; link: StayDates }
  | { kind: "neither" };

export function compareLinkDates(
  url: string,
  vacation: StayDates | null
): LinkDatesComparison {
  if (!parseLink(url)) return { kind: "unsupported" };
  const link = linkDates(url);

  if (link && vacation) {
    return {
      kind: sameDates(link, vacation) ? "same" : "different",
      link,
      vacation,
    };
  }
  if (vacation) return { kind: "onlyVacation", vacation };
  return link ? { kind: "onlyLink", link } : { kind: "neither" };
}
