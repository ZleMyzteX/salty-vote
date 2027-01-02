/**
 * The websites whose listings the app knows, and their names for the UI. The website always follows from the link.
 *
 * No `$lib` imports: the tests run directly in Node.
 */

export type SiteId = "airbnb" | "novasol" | "booking";

export interface ListingSite {
  id: SiteId;
  name: string;
  /** Whether availability and price can be checked */
  checked: boolean;
  /** Whether title, picture and rating can be fetched */
  scraped: boolean;
}

// Keep in sync with AirbnbUrl, NovasolUrl and BookingUrl in the backend
const SITES: { host: RegExp; site: ListingSite }[] = [
  {
    host: /^(?:[a-z0-9-]+\.)?airbnb\.(?:com|cat|[a-z]{2}|com?\.[a-z]{2})$/,
    site: { id: "airbnb", name: "Airbnb", checked: true, scraped: true },
  },
  {
    host: /^(?:[a-z0-9-]+\.)?(?:novasol\.(?:com|co\.uk|us|dk|de|at|hr|it|no|nl|pl|se)|novasol-vacances\.fr|novasol-vacaciones\.es)$/,
    site: { id: "novasol", name: "Novasol", checked: true, scraped: true },
  },
  {
    host: /^(?:[a-z0-9-]+\.)*booking\.com$/,
    site: {
      id: "booking",
      name: "Booking.com",
      checked: false,
      scraped: false,
    },
  },
];

/** The website of a link, or null if it is unknown or the text is not a web address. */
export function siteOf(url: string | null | undefined): ListingSite | null {
  const trimmed = url?.trim() ?? "";
  // The URL class also accepts "https:airbnb.com", which the backend does not
  if (!/^https?:\/\//i.test(trimmed)) return null;
  try {
    const { hostname } = new URL(trimmed);
    return SITES.find(({ host }) => host.test(hostname))?.site ?? null;
  } catch {
    return null;
  }
}

/** "Airbnb", "Novasol", "Booking.com", or "the website" for everything else */
export function siteName(url: string | null | undefined): string {
  return siteOf(url)?.name ?? "the website";
}

/** For a website name at the start of a sentence: "the website" becomes "The website". */
export function sentenceStart(text: string): string {
  return text.charAt(0).toUpperCase() + text.slice(1);
}
