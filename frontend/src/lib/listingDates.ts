/**
 * Stay dates in listing links, and their comparison with a vote's vacation dates.
 * Days are ISO strings ("2027-07-03"), so no time zone can shift them.
 *
 * No `$lib` imports: the tests run directly in Node.
 */
import {
  siteOf,
  type ListingSite,
  type SiteId,
  // @ts-expect-error Node needs the extension, the project's tsconfig does not allow it
} from "./listingSite.ts";

/** A valid stay: both are real calendar days and check-out is after check-in. */
export interface StayDates {
  checkIn: string;
  checkOut: string;
}

interface DateSite {
  /** The dates in a link, or null if they are missing or invalid */
  readDates: (params: URLSearchParams) => StayDates | null;
  /** Parameter names and values for these dates */
  dateParams: (dates: StayDates) => [string, string][];
  /** The listing a link leads to, null for all other pages such as a search */
  listing: (url: URL) => string | null;
  /** The numbers of guests, which the price depends on */
  guests: (params: URLSearchParams) => number[];
}

const AIRBNB_ROOM = /^\/(?:[a-z-]+\/)?rooms\/(?:plus\/|luxury\/)?(\d+)\/?$/;
const AIRBNB_SHARE_LINK = /^\/[lh]\/[^/]+\/?$/;
// The house code ends the last part of the path: /holidayhome/labin-cli137 or /p/CLI137
const NOVASOL_CODE = /(?:^|[/-])([a-z]{1,3}\d{3,6})\/?$/i;
const NOVASOL_DATE = /^(\d{2})-(\d{2})-(\d{4})$/;

const DAY_MS = 86_400_000;

/** Missing, invalid and zero mean the same */
function guestCount(params: URLSearchParams, name: string): number {
  const value = params.get(name) ?? "";
  return /^\d+$/.test(value) ? Number(value) : 0;
}

/** For the websites whose links carry both days as ISO dates */
function isoDates(
  checkIn: string,
  checkOut: string
): Pick<DateSite, "readDates" | "dateParams"> {
  return {
    readDates: (params) =>
      toStayDates(params.get(checkIn), params.get(checkOut)),
    dateParams: (dates) => [
      [checkIn, dates.checkIn],
      [checkOut, dates.checkOut],
    ],
  };
}

/** Novasol's links carry the arrival as dd-MM-yyyy and the number of nights. */
function readNovasolDates(params: URLSearchParams): StayDates | null {
  const start = NOVASOL_DATE.exec(params.get("start") ?? "");
  const nights = params.get("nights") ?? "";
  if (!start || !/^\d{1,3}$/.test(nights)) return null;

  const [, day, month, year] = start;
  const checkIn = `${year}-${month}-${day}`;
  const arrival = isoToDate(checkIn);
  if (!arrival) return null;
  // UTC has no days of 23 or 25 hours
  const departure = new Date(arrival.getTime() + Number(nights) * DAY_MS);
  return toStayDates(checkIn, dateToIso(departure));
}

function novasolDateParams({
  checkIn,
  checkOut,
}: StayDates): [string, string][] {
  const [year, month, day] = checkIn.split("-");
  const nights =
    (isoToDate(checkOut)!.getTime() - isoToDate(checkIn)!.getTime()) / DAY_MS;
  return [
    ["start", `${day}-${month}-${year}`],
    ["nights", String(nights)],
  ];
}

/** How the links of each website carry their dates; a new website is one more entry. */
const SITES: Record<SiteId, DateSite> = {
  airbnb: {
    ...isoDates("check_in", "check_out"),
    // A room is the same on every country domain; only the website knows where a share link leads
    listing: ({ hostname, pathname }) =>
      AIRBNB_ROOM.exec(pathname)?.[1] ??
      (AIRBNB_SHARE_LINK.test(pathname) ? hostname + pathname : null),
    guests: (params) =>
      ["adults", "children", "infants", "pets"].map((name) =>
        guestCount(params, name)
      ),
  },
  novasol: {
    readDates: readNovasolDates,
    dateParams: novasolDateParams,
    listing: ({ pathname }) =>
      NOVASOL_CODE.exec(pathname)?.[1].toUpperCase() ?? null,
    // The website also accepts Airbnb's names and assumes 2 adults if there are none
    guests: (params) => [
      guestCount(params, "adult") || guestCount(params, "adults") || 2,
      guestCount(params, "child") || guestCount(params, "children"),
      guestCount(params, "infant"),
      guestCount(params, "pets"),
    ],
  },
  booking: {
    ...isoDates("checkin", "checkout"),
    // Never checked, so no listing or guests are needed
    listing: () => null,
    guests: () => [],
  },
};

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

function parseLink(
  url: string
): { info: ListingSite; site: DateSite; url: URL } | null {
  const info = siteOf(url);
  return info
    ? { info, site: SITES[info.id], url: new URL(url.trim()) }
    : null;
}

/** The dates in a listing link, or null if they are missing or invalid or the site is unknown. */
export function linkDates(url: string): StayDates | null {
  const link = parseLink(url);
  return link ? link.site.readDates(link.url.searchParams) : null;
}

/**
 * Listing, dates and guests of a link as one key: links with the same key have the same availability and price.
 * Null if there is nothing to check instantly: unknown or unchecked site, no listing, or no dates.
 */
export function checkTarget(url: string): string | null {
  const link = parseLink(url);
  if (!link || !link.info.checked) return null;
  const dates = link.site.readDates(link.url.searchParams);
  const listing = link.site.listing(link.url);
  if (!dates || !listing) return null;

  const guests = link.site.guests(link.url.searchParams);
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
  const missing = new Map(link.site.dateParams(dates));
  const dateNames = new Set(missing.keys());

  const segments = (query ? query.split("&") : []).flatMap((segment) => {
    const [name] = new URLSearchParams(`?${segment}`).keys();
    if (name === undefined || !dateNames.has(name)) return [segment];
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
