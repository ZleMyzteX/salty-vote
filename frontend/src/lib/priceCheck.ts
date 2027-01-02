/**
 * Compares the price someone entered with what the website charges for the stay in the link.
 *
 * No `$lib` imports: the tests run directly in Node.
 */
// @ts-expect-error Node needs the extension, the project's tsconfig does not allow it
import { sentenceStart } from "./listingSite.ts";

/** Like the generated StayPriceDto: EUR for the whole stay. */
export interface StayPrice {
  total: number;
  /** Missing if the link does not say; the website's price is then the one for 1 guest */
  guests?: number | null;
  nights: number;
}

export type PriceVerdict =
  /** The website gave no price, so there is nothing to say */
  | { kind: "noPrice" }
  | { kind: "notEntered" }
  | { kind: "guestsUnknown" }
  | { kind: "matches" }
  | { kind: "perNight" }
  /** In EUR, positive if the website charges more than entered */
  | { kind: "differs"; difference: number };

// Whole cents: 1007.1 - 987.35 is not exactly 19.75, which would decide wrongly at the limit
const TOLERANCE_CENTS = 200;
const TOLERANCE_PERCENT = 2;

const EURO = new Intl.NumberFormat("en", {
  style: "currency",
  currency: "EUR",
  trailingZeroDisplay: "stripIfInteger",
  // TypeScript does not know trailingZeroDisplay yet
} as Intl.NumberFormatOptions);

/** "€1,005" or "€1,047.20" */
export function formatEuro(amount: number): string {
  return EURO.format(amount);
}

/** 0 for everything that is not a price: empty, 0, negative or NaN */
function toCents(amount: number | null | undefined): number {
  const cents = Math.round((amount ?? 0) * 100);
  return Number.isFinite(cents) && cents > 0 ? cents : 0;
}

/** Whether a price was entered at all; an empty field is null or 0. */
export function isEntered(price: number | null | undefined): boolean {
  return toCents(price) > 0;
}

export function samePrice(
  a: number | null | undefined,
  b: number | null | undefined
): boolean {
  return toCents(a) === toCents(b);
}

/** Without guests in the link, a price must neither be compared nor filled in. */
export function guestsKnown(price: StayPrice): boolean {
  return (price.guests ?? 0) > 0;
}

/**
 * The first match wins.
 *
 * Equal means a difference of at most €2 or 2 % of the website's price, whichever is larger. That price is the
 * base because it is the correct one: the limit then does not depend on how wrong the entered price is.
 * A price per night has the same tolerance, based on the website's price per night. For one night this is the same
 * comparison, so it always counts as "matches".
 */
export function checkPrice(
  entered: number | null | undefined,
  price: StayPrice | null | undefined
): PriceVerdict {
  const total = toCents(price?.total);
  if (!price || !total) return { kind: "noPrice" };
  const own = toCents(entered);
  if (!own) return { kind: "notEntered" };
  if (!guestsKnown(price)) return { kind: "guestsUnknown" };
  if (withinTolerance(own, total, 1)) return { kind: "matches" };
  if (price.nights > 1 && withinTolerance(own, total, price.nights)) {
    return { kind: "perNight" };
  }
  return { kind: "differs", difference: (total - own) / 100 };
}

/** Compares own with total / nights, multiplied by nights so that everything stays a whole number. */
function withinTolerance(own: number, total: number, nights: number): boolean {
  const difference = Math.abs(own * nights - total);
  return (
    difference <= TOLERANCE_CENTS * nights ||
    difference * 100 <= TOLERANCE_PERCENT * total
  );
}

function count(amount: number, unit: string): string {
  return `${amount} ${unit}${amount === 1 ? "" : "s"}`;
}

/** "Airbnb: €1,005 for 4 guests"; `site` is a name as siteName gives it */
export function sitePriceText(site: string, price: StayPrice): string {
  const guests = guestsKnown(price) ? price.guests! : 1;
  return `${sentenceStart(site)}: ${formatEuro(price.total)} for ${count(
    guests,
    "guest"
  )}`;
}

/** What to show next to the entered price, and the explanation for the tooltip. */
export function verdictTexts(
  site: string,
  verdict: PriceVerdict,
  price: StayPrice
): { text: string; explanation: string } {
  const total = formatEuro(price.total);
  const stay = `for ${count(
    guestsKnown(price) ? price.guests! : 1,
    "guest"
  )} and ${count(price.nights, "night")}`;
  // Novasol's price leaves out what depends on the stay itself
  const included =
    site === "Novasol"
      ? "without costs settled on site, such as electricity or a deposit"
      : "including taxes and fees";
  const charges = `${sentenceStart(
    site
  )} charges ${total} ${stay}, ${included}.`;
  const addGuests =
    "The link does not say how many guests. Add them to the link to compare the price.";

  switch (verdict.kind) {
    case "noPrice":
      return { text: "", explanation: "" };
    case "notEntered":
      return {
        text: sitePriceText(site, price),
        explanation: guestsKnown(price) ? charges : `${charges} ${addGuests}`,
      };
    case "guestsUnknown":
      return {
        text: sitePriceText(site, price),
        explanation: `${charges} ${addGuests}`,
      };
    case "matches":
      return { text: `Matches ${site}'s price`, explanation: charges };
    case "perNight":
      return {
        text: `per night, ${total} in total`,
        explanation: `The entered price is the one per night. ${charges}`,
      };
    case "differs": {
      const sign = verdict.difference < 0 ? "−" : "+";
      const amount = formatEuro(Math.abs(verdict.difference));
      return {
        text: `${sentenceStart(site)}: ${total} (${sign}${amount})`,
        explanation: `${charges} That is ${amount} ${
          verdict.difference < 0 ? "less" : "more"
        } than entered.`,
      };
    }
  }
}
