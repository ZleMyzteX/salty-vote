// Run in frontend/ with: node --test src/lib/priceCheck.test.ts
// Needs Node 22.18 or newer, which runs TypeScript directly.
// @ts-expect-error the project has no @types/node
import { test } from "node:test";
// @ts-expect-error the project has no @types/node
import assert from "node:assert/strict";
import {
  checkPrice,
  formatEuro,
  samePrice,
  sitePriceText,
  verdictTexts,
  // @ts-expect-error Node needs the extension, the project's tsconfig does not allow it
} from "./priceCheck.ts";

const STAY = { total: 1005, guests: 4, nights: 5 };
const kind = (entered: number | null | undefined, price = STAY) =>
  checkPrice(entered, price).kind;
const text = (
  entered: number,
  price: Parameters<typeof sitePriceText>[1],
  site = "Airbnb"
) => verdictTexts(site, checkPrice(entered, price), price).text;

test("says nothing without a price from Airbnb", () => {
  assert.equal(checkPrice(785, undefined).kind, "noPrice");
  assert.equal(checkPrice(0, null).kind, "noPrice");
  assert.equal(kind(785, { ...STAY, total: NaN }), "noPrice");
  assert.equal(kind(785, { ...STAY, total: 0 }), "noPrice");
});

test("everything that is not a price counts as not entered", () => {
  for (const entered of [0, null, undefined, NaN, -5, Infinity, 0.001]) {
    assert.equal(kind(entered), "notEntered", String(entered));
  }
  assert.equal(
    checkPrice(0, { total: 785, nights: 5 }).kind,
    "notEntered",
    "comes before unknown guests"
  );
  assert.equal(text(0, STAY), "Airbnb: €1,005 for 4 guests");
});

test("never judges a price without knowing the guests", () => {
  for (const guests of [undefined, null, 0]) {
    const price = { total: 785, guests, nights: 5 };
    for (const entered of [1, 157, 785, 5000]) {
      assert.equal(checkPrice(entered, price).kind, "guestsUnknown");
    }
    assert.equal(text(500, price), "Airbnb: €785 for 1 guest");
    assert.match(
      verdictTexts("Airbnb", checkPrice(500, price), price).explanation,
      /Add them to the link/
    );
  }
});

test("tolerates 2 % of Airbnb's price, including the limit", () => {
  // 2 % of 1005 is 20.10
  assert.equal(kind(984.9), "matches");
  assert.equal(kind(1025.1), "matches");
  assert.equal(kind(984.89), "differs");
  assert.equal(kind(1025.11), "differs");
});

test("tolerates €2 for low prices, including the limit", () => {
  const cheap = { total: 64.1, guests: 2, nights: 3 };
  // 64.1 - 62.1 is slightly less, and 66.1 - 64.1 slightly more than 2 in floating point
  assert.equal(kind(62.1, cheap), "matches");
  assert.equal(kind(66.1, cheap), "matches");
  assert.equal(kind(62.09, cheap), "differs");
  assert.equal(kind(66.11, cheap), "differs");
  // Both limits are the same at 100
  assert.equal(kind(98, { ...cheap, total: 100 }), "matches");
  assert.equal(kind(97.99, { ...cheap, total: 100 }), "differs");
});

test("decides correctly at the limit for every cent", () => {
  for (let cents = 10_000; cents < 200_000; cents += 50) {
    const price = { total: cents / 100, guests: 2, nights: 1 };
    // 2 % of a multiple of 50 cents is a whole number of cents
    const limit = cents / 50;
    assert.equal(kind((cents - limit) / 100, price), "matches", `${cents}`);
    assert.equal(kind((cents + limit) / 100, price), "matches", `${cents}`);
    assert.equal(kind((cents - limit - 1) / 100, price), "differs", `${cents}`);
    assert.equal(kind((cents + limit + 1) / 100, price), "differs", `${cents}`);
  }
});

test("recognises the price per night", () => {
  // 201 a night, 2 % of it is 4.02
  assert.equal(kind(201), "perNight");
  assert.equal(kind(196.98), "perNight");
  assert.equal(kind(205.02), "perNight");
  assert.equal(kind(196.97), "differs");
  assert.equal(kind(205.03), "differs");
  assert.equal(text(201, STAY), "per night, €1,005 in total");
  // 1000 / 7 is not a whole number of cents
  assert.equal(kind(142.86, { ...STAY, total: 1000, nights: 7 }), "perNight");
});

test("one night is a match, not a price per night", () => {
  const price = { total: 200, guests: 2, nights: 1 };
  assert.equal(kind(200, price), "matches");
  assert.equal(kind(100, price), "differs");
  assert.equal(kind(100, { ...price, nights: 0 }), "differs");
});

test("shows the difference with its sign", () => {
  assert.deepEqual(checkPrice(785, STAY), { kind: "differs", difference: 220 });
  assert.equal(text(785, STAY), "Airbnb: €1,005 (+€220)");
  assert.equal(text(1200, STAY), "Airbnb: €1,005 (−€195)");
  assert.equal(
    text(1000.1, { ...STAY, total: 1047.2 }),
    "Airbnb: €1,047.20 (+€47.10)"
  );
});

test("uses singular and plural", () => {
  const price = { total: 90, guests: 1, nights: 1 };
  assert.equal(sitePriceText("Airbnb", price), "Airbnb: €90 for 1 guest");
  assert.match(
    verdictTexts("Airbnb", checkPrice(90, price), price).explanation,
    /€90 for 1 guest and 1 night,/
  );
  assert.match(
    verdictTexts("Airbnb", checkPrice(1005, STAY), STAY).explanation,
    /€1,005 for 4 guests and 5 nights,/
  );
});

test("shows cents only when there are some", () => {
  assert.equal(formatEuro(1005), "€1,005");
  assert.equal(formatEuro(1047.2), "€1,047.20");
  assert.equal(samePrice(1047.2, 1047.2000000001), true);
  assert.equal(samePrice(null, 0), true);
  assert.equal(samePrice(1005, 1005.01), false);
});

test("names the website in every text", () => {
  assert.equal(text(0, STAY, "Novasol"), "Novasol: €1,005 for 4 guests");
  assert.equal(text(1005, STAY, "Novasol"), "Matches Novasol's price");
  assert.equal(text(785, STAY, "Booking.com"), "Booking.com: €1,005 (+€220)");
  assert.equal(
    text(0, STAY, "the website"),
    "The website: €1,005 for 4 guests"
  );
  assert.equal(text(1005, STAY, "the website"), "Matches the website's price");
  assert.equal(text(785, STAY, "the website"), "The website: €1,005 (+€220)");
});

test("says what the price includes", () => {
  const explanation = (site: string) =>
    verdictTexts(site, checkPrice(1005, STAY), STAY).explanation;
  assert.equal(
    explanation("Airbnb"),
    "Airbnb charges €1,005 for 4 guests and 5 nights, including taxes and fees."
  );
  assert.equal(
    explanation("Novasol"),
    "Novasol charges €1,005 for 4 guests and 5 nights, without costs settled on site, such as electricity or a deposit."
  );
  assert.match(explanation("the website"), /^The website charges €1,005/);
});
