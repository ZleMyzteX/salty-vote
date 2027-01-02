// Run in frontend/ with: node --test src/lib/listingSite.test.ts
// Needs Node 22.18 or newer, which runs TypeScript directly.
// @ts-expect-error the project has no @types/node
import { test } from "node:test";
// @ts-expect-error the project has no @types/node
import assert from "node:assert/strict";
import {
  sentenceStart,
  siteName,
  siteOf,
  // @ts-expect-error Node needs the extension, the project's tsconfig does not allow it
} from "./listingSite.ts";

test("knows the websites, their names and what can be fetched from them", () => {
  assert.deepEqual(siteOf("https://www.airbnb.de/rooms/1"), {
    id: "airbnb",
    name: "Airbnb",
    checked: true,
    scraped: true,
  });
  assert.deepEqual(siteOf("https://www.novasol.com/holidayhome/cli137"), {
    id: "novasol",
    name: "Novasol",
    checked: true,
    scraped: true,
  });
  assert.deepEqual(siteOf(" HTTP://WWW.BOOKING.COM/hotel/at/x.html "), {
    id: "booking",
    name: "Booking.com",
    checked: false,
    scraped: false,
  });
});

test("knows every Novasol country domain", () => {
  const domains = "com co.uk us dk de at hr it no nl pl se"
    .split(" ")
    .map((tld) => `novasol.${tld}`)
    .concat("novasol-vacances.fr", "novasol-vacaciones.es");
  for (const domain of domains) {
    for (const host of [domain, `www.${domain}`]) {
      assert.equal(siteName(`https://${host}/p/CLI137`), "Novasol", host);
    }
  }
});

test("knows Booking.com and its subdomains", () => {
  for (const host of ["booking.com", "secure.booking.com", "a.b.booking.com"]) {
    assert.equal(siteName(`https://${host}/x`), "Booking.com", host);
  }
});

test("calls everything else the website", () => {
  for (const url of [
    "https://novasol.evil.com/p/CLI137",
    "https://www.novasol.com.evil.com",
    "https://www.novasol.fr",
    "https://notnovasol.com",
    "https://notbooking.com",
    "https://booking.com.evil.com",
    "https://www.booking.de",
    "https://example.com/?url=https://www.airbnb.com",
    "https://example.com/novasol",
    "www.booking.com",
    "https://",
    "",
    null,
    undefined,
  ]) {
    assert.equal(siteOf(url), null, String(url));
    assert.equal(siteName(url), "the website", String(url));
  }
});

test("capitalises a name that starts a sentence", () => {
  assert.equal(sentenceStart("the website"), "The website");
  assert.equal(sentenceStart("Booking.com"), "Booking.com");
});
