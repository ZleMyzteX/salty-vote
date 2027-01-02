// Run in frontend/ with: node --test src/lib/listingDates.test.ts
// Needs Node 22.18 or newer, which runs TypeScript directly.
// @ts-expect-error the project has no @types/node
import { test } from "node:test";
// @ts-expect-error the project has no @types/node
import assert from "node:assert/strict";
import {
  checkTarget,
  compareLinkDates,
  dateToIso,
  formatDateRange,
  isoToDate,
  linkDates,
  toStayDates,
  vacationDatesError,
  withDates,
  // @ts-expect-error Node needs the extension, the project's tsconfig does not allow it
} from "./listingDates.ts";

const ROOM = "https://www.airbnb.com/rooms/123";
const JULY = { checkIn: "2027-07-03", checkOut: "2027-07-10" };
const DATED = `${ROOM}?check_in=2027-07-03&check_out=2027-07-10`;

test("reads the dates on every Airbnb domain", () => {
  for (const host of [
    "airbnb.com",
    "www.airbnb.com",
    "de.airbnb.com",
    "www.airbnb.de",
    "www.airbnb.cat",
    "www.airbnb.co.uk",
    "www.airbnb.com.au",
    "WWW.AIRBNB.CH",
  ]) {
    const url = `https://${host}/rooms/1?check_in=2027-07-03&check_out=2027-07-10`;
    assert.deepEqual(linkDates(url), JULY, host);
  }
});

test("ignores other hosts and schemes", () => {
  const query = "/rooms/1?check_in=2027-07-03&check_out=2027-07-10";
  for (const origin of [
    "https://airbnb.evil.com",
    "https://www.airbnb.com.evil.com",
    "https://notairbnb.com",
    "https://a.b.airbnb.com",
    "https://www.airbnb.info",
    "https://www.airbnb.com@evil.com",
    "https://example.com",
    "ftp://www.airbnb.com",
    "https:www.airbnb.com",
    "www.airbnb.com",
  ]) {
    const url = origin + query;
    assert.equal(linkDates(url), null, origin);
    assert.equal(withDates(url, JULY), url, origin);
    assert.equal(compareLinkDates(url, JULY).kind, "unsupported", origin);
  }
});

test("tolerates surrounding whitespace, http and a port", () => {
  assert.deepEqual(linkDates(`  ${DATED}\n`), JULY);
  assert.deepEqual(
    linkDates(
      "http://airbnb.com:80/rooms/1?check_in=2027-07-03&check_out=2027-07-10"
    ),
    JULY
  );
});

test("missing, invalid or reversed dates count as no dates", () => {
  for (const query of [
    "",
    "?check_in=2027-07-03",
    "?check_out=2027-07-10",
    "?check_in=&check_out=",
    "?check_in=2027-02-30&check_out=2027-03-05",
    "?check_in=2027-02-20&check_out=2027-02-29",
    "?check_in=2027-13-01&check_out=2027-13-05",
    "?check_in=2027-7-3&check_out=2027-7-10",
    "?check_in=03.07.2027&check_out=10.07.2027",
    "?check_in=2027-07-10&check_out=2027-07-03",
    "?check_in=2027-07-03&check_out=2027-07-03",
  ]) {
    assert.equal(linkDates(ROOM + query), null, query);
  }
  assert.notEqual(
    linkDates(`${ROOM}?check_in=2028-02-28&check_out=2028-02-29`),
    null
  );
});

test("adds dates to a link without any", () => {
  assert.equal(withDates(ROOM, JULY), DATED);
  assert.equal(withDates(`${ROOM}?`, JULY), DATED);
  assert.equal(withDates(` ${ROOM} `, JULY), DATED);
  assert.equal(withDates(`${ROOM}#photos`, JULY), `${DATED}#photos`);
});

test("replaces dates and keeps everything else as it was", () => {
  assert.equal(
    withDates(
      `${ROOM}?b=%20x+y&check_out=2026-01-09&tag=a%2Cb,c&check_in=2026-01-02&flag&b=2&e=#a?check_in=1&b`,
      JULY
    ),
    `${ROOM}?b=%20x+y&check_out=2027-07-10&tag=a%2Cb,c&check_in=2027-07-03&flag&b=2&e=#a?check_in=1&b`
  );
});

test("completes a single date and drops repeated ones", () => {
  assert.equal(
    withDates(`${ROOM}?check_out=nonsense&adults=2`, JULY),
    `${ROOM}?check_out=2027-07-10&adults=2&check_in=2027-07-03`
  );
  assert.equal(
    withDates(
      `${ROOM}?check_in=2026-01-01&a=1&check%5Fin=2026-01-02&check_out=`,
      JULY
    ),
    `${ROOM}?check_in=2027-07-03&a=1&check_out=2027-07-10`
  );
  assert.equal(withDates(DATED, JULY), DATED);
});

test("compares the link with the vacation dates", () => {
  const august = { checkIn: "2027-08-01", checkOut: "2027-08-08" };
  assert.deepEqual(compareLinkDates(DATED, JULY), {
    kind: "same",
    link: JULY,
    vacation: JULY,
  });
  assert.deepEqual(compareLinkDates(DATED, august), {
    kind: "different",
    link: JULY,
    vacation: august,
  });
  assert.deepEqual(compareLinkDates(ROOM, JULY), {
    kind: "onlyVacation",
    vacation: JULY,
  });
  assert.deepEqual(compareLinkDates(DATED, null), {
    kind: "onlyLink",
    link: JULY,
  });
  assert.deepEqual(compareLinkDates(ROOM, null), { kind: "neither" });
  for (const link of ["", "  ", "https://", "nonsense"]) {
    assert.equal(compareLinkDates(link, JULY).kind, "unsupported", link);
    assert.equal(compareLinkDates(link, null).kind, "unsupported", link);
  }
});

test("sends and shows the same calendar day in every time zone", () => {
  // Includes the days on which clocks change in New York and Auckland
  for (const day of ["2027-01-01", "2027-03-14", "2027-04-04", "2027-12-31"]) {
    // As in the generated VacationDatesDtoToJSON and VacationDatesDtoFromJSON.
    // Node cannot import those, because their own imports have no extension
    const sent = isoToDate(day)!.toISOString().substring(0, 10);
    assert.equal(sent, day);
    assert.equal(dateToIso(new Date(sent)), day);
  }
});

test("converts missing and invalid days to null", () => {
  for (const iso of [null, undefined, "", "2027-02-30", "2027-07-03T00:00"]) {
    assert.equal(isoToDate(iso), null);
  }
  assert.equal(dateToIso(undefined), null);
  assert.equal(dateToIso(new Date(NaN)), null);
  assert.equal(toStayDates("2027-07-03", null), null);
});

test("vacation dates are optional but complete and in order", () => {
  assert.equal(vacationDatesError("", ""), null);
  assert.equal(vacationDatesError("2027-07-03", "2027-07-10"), null);
  assert.match(vacationDatesError("2027-07-03", "")!, /both/);
  assert.match(vacationDatesError(null, "2027-07-10")!, /both/);
  assert.match(vacationDatesError("2027-02-30", "2027-07-10")!, /not valid/);
  assert.match(vacationDatesError("2027-07-10", "2027-07-03")!, /after/);
  assert.match(vacationDatesError("2027-07-03", "2027-07-03")!, /after/);
});

test("formats ranges without repeating month and year", () => {
  assert.equal(formatDateRange(JULY), "3–10 Jul 2027");
  assert.equal(
    formatDateRange({ checkIn: "2027-07-28", checkOut: "2027-08-04" }),
    "28 Jul – 4 Aug 2027"
  );
  assert.equal(
    formatDateRange({ checkIn: "2027-12-28", checkOut: "2028-01-04" }),
    "28 Dec 2027 – 4 Jan 2028"
  );
});

test("links with the same listing, dates and guests have the same target", () => {
  const target = checkTarget(`${DATED}&adults=4&children=2`);
  for (const url of [
    ` ${DATED}&children=2&adults=4&source=x#photos `,
    "http://airbnb.de/de/rooms/plus/123/?adults=4&children=2&infants=0&pets=x&check_out=2027-07-10&check_in=2027-07-03",
  ]) {
    assert.equal(checkTarget(url), target, url);
  }
  for (const url of [
    DATED,
    `${DATED}&adults=2&children=4`,
    `${DATED}&adults=4&children=2&pets=1`,
    `${DATED}&adults=4&children=2`.replace("123", "124"),
    `${DATED}&adults=4&children=2`.replace("07-10", "07-11"),
  ]) {
    assert.notEqual(checkTarget(url), null, url);
    assert.notEqual(checkTarget(url), target, url);
  }
});

test("only listings with dates have a target", () => {
  const query = "?check_in=2027-07-03&check_out=2027-07-10";
  for (const url of [
    ROOM,
    `${ROOM}?check_in=2027-07-03`,
    `https://www.airbnb.com/s/Rome/homes${query}`,
    `https://www.airbnb.com/rooms/${query}`,
    `https://example.com/rooms/123${query}`,
    "https://www.novasol.com/rooms/123?start=03-07-2027&nights=7",
    "",
  ]) {
    assert.equal(checkTarget(url), null, url);
  }
  const share = checkTarget(`https://www.airbnb.com/l/abc${query}`);
  assert.notEqual(share, null);
  assert.notEqual(checkTarget(`https://www.airbnb.com/l/abd${query}`), share);
});

const HOUSE = "https://www.novasol.com/holidayhome/labin-cli137";
const DATED_HOUSE = `${HOUSE}?start=03-07-2027&nights=7`;
const HOTEL = "https://www.booking.com/hotel/at/sacher-wien.html";
const DATED_HOTEL = `${HOTEL}?checkin=2027-07-03&checkout=2027-07-10`;

test("reads and writes the dates of every website", () => {
  for (const [bare, dated] of [
    [ROOM, DATED],
    [HOUSE, DATED_HOUSE],
    [HOTEL, DATED_HOTEL],
  ]) {
    assert.deepEqual(linkDates(dated), JULY, dated);
    assert.equal(linkDates(bare), null, bare);
    assert.equal(withDates(bare, JULY), dated);
    assert.equal(withDates(dated, JULY), dated);
    // Over the change of the clocks, the end of a month and of a year
    for (const stay of [
      { checkIn: "2027-03-13", checkOut: "2027-03-15" },
      { checkIn: "2027-10-30", checkOut: "2027-11-08" },
      { checkIn: "2027-12-28", checkOut: "2028-01-04" },
      { checkIn: "2028-02-28", checkOut: "2028-03-01" },
    ]) {
      assert.deepEqual(linkDates(withDates(bare, stay)), stay, bare);
      assert.deepEqual(linkDates(withDates(dated, stay)), stay, dated);
    }
  }
});

test("replaces Novasol and Booking dates and keeps everything else", () => {
  assert.equal(
    withDates(
      `${HOUSE}?b=%20x+y&nights=3&adult=2&start=2027-01-02&tag=a%2Cb#map`,
      JULY
    ),
    `${HOUSE}?b=%20x+y&nights=7&adult=2&start=03-07-2027&tag=a%2Cb#map`
  );
  assert.equal(
    withDates(`${HOTEL}?aid=1%2B2&checkout=2027-01-09&no_rooms=1`, JULY),
    `${HOTEL}?aid=1%2B2&checkout=2027-07-10&no_rooms=1&checkin=2027-07-03`
  );
});

test("Novasol dates need a valid dd-MM-yyyy day and at least one night", () => {
  for (const query of [
    "?start=03-07-2027",
    "?nights=7",
    "?start=2027-07-03&nights=7",
    "?date=03-07-2027&nights=7",
    "?start=31-02-2027&nights=7",
    "?start=3-7-2027&nights=7",
    "?start=03-07-2027&nights=0",
    "?start=03-07-2027&nights=-1",
    "?start=03-07-2027&nights=1.5",
    "?check_in=2027-07-03&check_out=2027-07-10",
  ]) {
    assert.equal(linkDates(HOUSE + query), null, query);
  }
});

test("compares the dates of Novasol and Booking links", () => {
  assert.equal(compareLinkDates(DATED_HOUSE, JULY).kind, "same");
  assert.equal(compareLinkDates(DATED_HOTEL, JULY).kind, "same");
  assert.equal(compareLinkDates(HOTEL, JULY).kind, "onlyVacation");
});

test("the same Novasol house has the same target on every domain", () => {
  const target = checkTarget(DATED_HOUSE);
  assert.notEqual(target, null);
  for (const url of [
    "https://www.novasol.de/ferienhaus/x-CLI137?nights=7&start=03-07-2027&adult=2",
    "https://novasol.dk/p/CLI137?start=03-07-2027&nights=7&adults=2&child=0",
    "https://www.novasol-vacances.fr/a/b/wrong-slug-cli137/?start=03-07-2027&nights=7&source=x",
    "https://www.novasol.com/holidayhome/cli137?start=03-07-2027&nights=7",
  ]) {
    assert.equal(checkTarget(url), target, url);
  }
  for (const url of [
    `${DATED_HOUSE}&adult=4`,
    `${DATED_HOUSE}&child=1`,
    `${DATED_HOUSE}&pets=1`,
    DATED_HOUSE.replace("cli137", "a1053"),
    DATED_HOUSE.replace("nights=7", "nights=8"),
  ]) {
    assert.notEqual(checkTarget(url), null, url);
    assert.notEqual(checkTarget(url), target, url);
  }
  assert.equal(
    checkTarget(`${DATED_HOUSE}&children=1`),
    checkTarget(`${DATED_HOUSE}&child=1`)
  );
});

test("Novasol needs a house code, and Booking is never checked", () => {
  const query = "?start=03-07-2027&nights=7";
  for (const url of [
    HOUSE,
    `https://www.novasol.com/p/1${query}`,
    `https://www.novasol.com/holidayhome/cli13${query}`,
    `https://www.novasol.com/holidayhome/cli1370000${query}`,
    `https://www.novasol.com/holidayhome/xcli1370${query}`,
    `https://www.novasol.com/holidayhome/cli137/reviews${query}`,
    `https://www.novasol.com/${query}`,
    DATED_HOTEL,
    `${DATED_HOTEL}&group_adults=2`,
  ]) {
    assert.equal(checkTarget(url), null, url);
  }
});
