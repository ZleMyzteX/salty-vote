# Plan: Novasol and Booking.com listings

Status: implemented on `feat/booking-novasol`, not deployed (WP6) · Builds on `listing-availability-check.md` and `listing-price-check.md` · Repo: `salty-vote`

## 1. Goal

- **Novasol** gets what Airbnb has: scraping, daily availability check, price, instant check on paste, date hints, pause after a block.
- **Booking.com** gets basic support: recognised, correctly labelled, dates read from the link and compared with the vacation dates. No scraping, dot or price, because the site blocks plain requests (section 2.2).
- The UI names the right website everywhere instead of always "Airbnb".

Not in scope: solving Booking's bot challenge, a headless browser, renaming `airbnb*` fields, DTOs, endpoints or columns, manual picture upload.

**No migration, no API change, no client regeneration.** The website always follows from the link, and the tables already store `site` and `target`.

## 2. Findings

Tested on 2027-01-02 from a home connection with the app's user agent, without cookies. Nothing was tested from the production server.

### 2.1 Novasol: full support is possible

#### Links

| Fact | Evidence |
|---|---|
| The house code is the last `-` part of the last path segment: `/holidayhome/labin-cli137` → `CLI137` | Codes seen: `cli137`, `a1053`, `b40034`, `i58056`, `p52476` → `[a-z]{1,3}\d{3,6}` |
| The rest of the slug does not matter | `/holidayhome/cli137` and `/holidayhome/wrong-slug-cli137` both return 200 |
| Old links work | `/p/CLI137` → 301 to `/holidayhome/croatia/istria/rabac/holiday-home-labin-cli137` |
| The same code is used on all country sites, only the path word differs | `hreflang` list: novasol `.com .co.uk .us .dk .de .at .hr .it .no .nl .pl .se`, plus `novasol-vacances.fr` and `novasol-vacaciones.es` |
| Dates are `start=dd-MM-yyyy&nights=N` | `start=03-07-2027` is understood. **`start=2027-07-03` and `date=…` are ignored** |
| Guests are `adult`, `child`, `infant`, `pets` | The server redirects `adults`/`children` to `adult`/`child` |
| Without guests, the page assumes 2 adults | `guests` in the page data |

#### Page

- Server-rendered. `<script type="application/ld+json">` with `@type: VacationRental` has `name`, `image[]`, `latitude`/`longitude` (as strings), `aggregateRating.ratingValue` (out of 5) and `reviewCount`. No address, so no city.
- `og:type` is `website`, also on the 404 page. Do not use it as a marker.
- Missing house: HTTP 404.
- No availability or price in the HTML.
- 1.5 MB uncompressed. jsoup cuts off at 2 MB by default, so raise the limit.
- Pictures load without a `Referer`.

#### Availability and price

These are the requests the page itself sends, all same-origin `GET`, without key, cookie or operation ID. They are undocumented and can change at any time.

```
GET https://www.novasol.com/api/pdp/saleability
    ?propertyCode=CLI137&date=2027-07-03&lengthOfStay=7&salesMarket=999&adults=2&children=0&pets=0

{"data":{"accommodationCode":"CLI137","currency":"EUR","isSaleable":true,"arrivalDate":"2027-07-03","lengthOfStay":7,
 "units":[{"unitId":"CLI137-1","unitCode":"CLI137-1","numberOfPetsAllowed":0}],
 "price":6034,"baseRentalPrice":6034,
 "priceBreakdown":{"costs":{"mandatoryFixedCosts":[…],"mandatoryVariableCosts":[…],"availableOptionalExtras":[…]}}}}
```

| Case | Answer |
|---|---|
| Free | 200, `isSaleable: true`, `price` |
| Taken (10–15 March) | 200, `isSaleable: false`, **still with a `price`** (1784) |
| Arrival on a Monday in high season | 200, `isSaleable: false`, still with a price |
| 4 nights where only whole weeks are sold | 200, `isSaleable: false`, still with a price |
| A pet where none are allowed | 200, `isSaleable: false`, still with a price |
| 20 adults in a house for 8 | 200, **`isSaleable: true`** |
| Unknown code | 404, `{"error":[{"message":"accommodationCode not found for id ZZZ999"}]}` |
| 35 nights | 400 (the site's own limit is 28) |
| `salesMarket=040` (Austria) | Same EUR price as `999` for two houses |
| `salesMarket=208` (Denmark) | **DKK** 45014 |
| 2 or 6 adults | Same price for two houses |

`isSaleable: false` does not say why. The calendar does:

```
GET https://www.novasol.com/api/pdp/search/calendar/start-date?propertyCode=CLI137&adults=2&salesMarket=999&brand=novasol
{"2027-03-01":{"maxLengthOfStay":9}, … "2027-03-05":{"maxLengthOfStay":5},"2027-03-15":{"maxLengthOfStay":28}, … "2027-07-03":{"maxLengthOfStay":28}, …}
```

Each entry is a possible arrival day, and the `maxLengthOfStay` nights from it are free. The union of all entries gives the free nights. This rule was run on the real answer and gave the right result for all three cases, plus a stay overlapping a booking. An unknown code returns `{}`. The calendar reached about 12 months ahead.

**Price meaning.** In the site's code, `price` contains the mandatory fixed costs. Mandatory *variable* costs, such as electricity per kWh or a deposit, are listed separately and not included. Not seen live: a house with a fixed cost above 0.

### 2.2 Booking.com: basic support only

| Request | Result |
|---|---|
| Hotel page, with and without dates, plain HTTP | HTTP **202** with an AWS WAF JavaScript challenge, 2 of 2 times. No listing data at all |
| The same page in a real browser | Works, after running the challenge script |

In the browser, the page has JSON-LD (`@type: Hotel`, name, image, rating **out of 10**; `addressLocality` holds the *street*) and room prices in the DOM. None of it reaches the server without solving the challenge. The earlier plans rule that out, and a browser does not exist in the production image.

The official route, the [Demand API](https://developers.booking.com/demand/docs/getting-started/prerequisites), includes availability and prices, but needs a contract as a Managed Affiliate Partner.

Links: `https://www.booking.com/hotel/at/sacher-wien.html?checkin=2027-07-05&checkout=2027-07-10&group_adults=2&group_children=0&no_rooms=1`, with ISO dates. Share links (`/Share-…`) and language variants (`….de.html`) were not tested; they only need the host for the label.

## 3. What can be reused

| Part | State |
|---|---|
| `AvailabilityCheckService`, scheduler, `ListingCheckService`, `RecentResults`, `AvailabilityReadService`, endpoint, tables | Generic. A new `AvailabilityChecker` component is enough, **no change** |
| `ScraperStrategy`, pause via `site`, retry and location retry | Generic |
| `instantCheck.ts` | Generic, only the word "Airbnb" in comments |
| `AirbnbPageClient`, `AirbnbPage` | Generic logic, tied to Airbnb by `AirbnbUrl.isAirbnb` and a hard-coded host → generalise |
| `isSameListing` in `VoteManagementService` **and** `ScrapeRetryService` | Airbnb only, duplicated → share |
| `listingDates.ts` `SITES` | One entry per site, but assumes two ISO date parameters → extend |
| `priceCheck.ts`, form, status and price components | "Airbnb" hard-coded in texts → parameter |

Today a Novasol link works only through the old `NovasolScraper`: guesses via CSS selectors, no `site`, so no pause after a block. It also uses "the first `img` on the page" and "Unknown Property" as fallbacks, which can store wrong data for a 404 page.

## 4. Design

### 4.1 Backend: websites and links

New in `scrape/scrapers/`:

```kotlin
/** Recognises the links of one website */
interface ListingSite {
    fun matches(url: String): Boolean
    /** The same for all links to a listing, whatever their dates; null if the link leads to no listing */
    fun toListingUrl(url: String): String?
}

object ListingSites {
    private val all = listOf(AirbnbUrl, NovasolUrl, BookingUrl)
    fun of(url: String): ListingSite?
    fun isSameListing(a: String, b: String): Boolean   // replaces both private copies
}
```

- `AirbnbUrl` implements it; its functions and tests stay.
- `NovasolUrl`: `SITE = "novasol"`, strict host regex for the domains in 2.1, `propertyCode(url)` (uppercase), `toListingUrl` → `https://www.novasol.com/holidayhome/{code lowercase}`, `stayDates(url)` from `start` + `nights` (1 or more), `guests(url)`. Reuse the query helpers of `AirbnbUrl`, moved to an internal file `LinkQuery.kt`. Accept `adults`/`children` too, as the site does.
- `BookingUrl`: host `booking.com` and subdomains; `toListingUrl` → host and path of `/hotel/{cc}/{name}.html` without the query, otherwise null.
- `validateListingLink`: Airbnb and Novasol links must lead to a listing (own message with an example each). Booking links are always accepted, because not all formats are known.

### 4.2 Backend: shared page client

Rename `AirbnbPageClient` → `ListingPageClient`, `AirbnbPage` → `ListingPage`, `AirbnbBlock` → `SiteBlock`, `AirbnbTestServer` → `ListingTestServer`. Changes:

- `block(now, site: ListingSite)` instead of the fixed `AirbnbUrl.isAirbnb`.
- The test-server mapping restores the **requested** host instead of `www.airbnb.com`.
- **HTTP 202 counts as a block**, next to 403, 429 and 503. This is how the AWS challenge looks, and Novasol's scripts use the same AWS WAF integration.
- `maxBodySize` of 10 MB.

Do this as its own commit, with all existing tests green.

### 4.3 Backend: Novasol scraper

Rewrite `NovasolScraper` along the lines of `AirbnbScraper`: `site = "novasol"`, fetch `toListingUrl`, throw `WebsiteBlockedException` on a block, parse, otherwise null.

- Generalise the JSON-LD part of `AirbnbListingParser` into `ListingJsonLd.parse(document, shiftedPin, pictureUrl: (String) -> String)`. The OpenGraph fallback and `?im_w=1200` stay Airbnb-only. `NovasolListingParser` uses it with `shiftedPin = false` and the unchanged picture URL.
- Always scraping www.novasol.com gives English titles, whatever the link's country.
- Without JSON-LD there is no result. **Remove all guessing fallbacks.**
- Move the picture download, now copied in both scrapers, into one `PictureDownloader`. Keep Novasol's headers.
- Then remove the `skrapeit` dependency; nothing else uses it.

### 4.4 Backend: Novasol checker, `availability/novasol/`

`NovasolAvailabilityChecker` with `site = "novasol"`, `showUnreachable = true`.

Target: `https://www.novasol.com/holidayhome/cli137?start=03-07-2027&nights=7&adult=2&child=1&pets=1`, zero values left out. **No guests in the link → `adult=2` in the target**, like the page itself. Null for past dates, as with Airbnb.

`NovasolClient` sends the two queries, always with `salesMarket=999`, so that prices are in EUR.

| Step | Answer | Result |
|---|---|---|
| Link without dates | Page: 404/410 → `GONE`, JSON-LD found → `LISTED`, else `UNREACHABLE` | 1 request |
| 1. `saleability` | `isSaleable = true` | `FREE` with price |
| | 404 | `GONE` |
| | Block status | `Blocked`, stop |
| | `isSaleable = false`, **ignore the price**; or 400 | Step 2 |
| | Anything else | `UNREACHABLE` |
| 2. `start-date` calendar | A night of the stay is not free, and is within 12 months | `BOOKED` |
| | A night is not free, and is later than that | `UNREACHABLE` (calendar may not reach that far) |
| | All nights free | `NOT_BOOKABLE` |
| | Block status / anything else | `Blocked` / `UNREACHABLE` |

- At most two requests per check. Stays over 28 nights skip step 1.
- `StayPrice(total = price, guests = adults + children, nights)`. Without `currency == "EUR"` or a positive price: no price, log a warning, keep `FREE`.
- `NovasolStayRules` is a pure function, like `AirbnbStayRules`.
- Known limits: 20 people in a house for 8 still shows green, as with Airbnb. A free gap shorter than the minimum stay may show as booked.
- Switch off with `availability.disabled-sites=novasol`. No new properties.

### 4.5 Backend: links that cannot be scraped

Today a Booking option would be queued as a failed scrape and retried with backoff forever, without ever sending a request.

- `ScrapeService.canScrape(url)`: whether a scraper exists.
- `ScrapeEventHandler` and `ScrapeRetryService.getFailedScrapesForRetry` skip such links.
- `rescrapeOption` answers 400 "Details cannot be fetched from this website" instead of 502.

Location: already works by hand in the form.

### 4.6 Frontend: one place for website names

New `frontend/src/lib/listingSite.ts`, without `$lib` imports so Node can test it:

```ts
export type SiteId = "airbnb" | "novasol" | "booking";
export interface ListingSite { id: SiteId; name: string; checked: boolean; scraped: boolean }
// "Airbnb" true/true, "Novasol" true/true, "Booking.com" false/false
export function siteOf(url: string | null | undefined): ListingSite | null;
/** "Airbnb", "Novasol", "Booking.com", or "the website" for everything else */
export function siteName(url: string | null | undefined): string;
```

Hosts as in the backend; move the host regex from `listingDates.ts` here. It replaces `platformName`, which calls **every** non-Novasol link "Airbnb" today.

**`listingDates.ts`**: replace `checkIn`/`checkOut` in `DateSite` with

```ts
readDates(params: URLSearchParams): StayDates | null;
/** Parameter names and values for these dates */
dateParams(dates: StayDates): [string, string][];
```

- Novasol: `start` (dd-MM-yyyy) and `nights`, converted in UTC. Booking: `checkin`, `checkout`.
- `withDates` keeps its text-based replacement, but uses `dateParams`.
- `checkTarget` returns null if the site is not `checked`, so no instant check is sent for Booking. Novasol: missing guests count as 2 adults, and `adults`/`children` are aliases, as in the backend.

**Labels**

| Where | Now | New |
|---|---|---|
| `ListingCard` | "View on Airbnb" only | Plus a **category badge** in the line with the rating: Airbnb, Novasol or Booking.com. None for other websites |
| `ListingCard` link | "View on {platformName}" | "View on {siteName}" |
| `ListingPrice` | "€785 on Airbnb" | "€785 on {site}" |
| `ListingStatus` | "No longer on Airbnb", "Airbnb gave no answer" | Site name from `link`. `NOT_BOOKABLE` for Novasol also mentions pets |
| `PriceCheckChip`, `priceCheck.ts` | "Airbnb: €1,005 for 4 guests" | `airbnbPriceText` → `sitePriceText(site, price)`, `verdictTexts(site, …)` |
| Price explanation | "including taxes and fees" | Novasol: "without costs settled on site, such as electricity or a deposit" |
| Form, link | "Airbnb link *" | "Listing link *", placeholder "Airbnb, Novasol or Booking.com link" |
| Form, price | "Airbnb price (€)" | "{site} price (€)", "Listing price (€)" while the link is empty or unknown |
| Form, price help and check | "What Airbnb charges…", "Checking on Airbnb…", "Use Airbnb's price" | Site name |
| `LinkDatesHint` | "Pick dates on Airbnb…", "…only the listing itself is checked" | Site name. Booking: "Booking.com cannot be checked automatically. Please enter the price yourself." plus the date comparison as usual |
| Validation (`optionForm.ts`, `create-vote`) | "Airbnb link are required", "Invalid Airbnb URL" | "listing link" |
| `votes/[id]` refresh button | Always | Hidden if the site is known and not `scraped` |
| `ListingCard` rating | "No reviews yet" | Unchanged; already hidden without scraped data |
| Map popup | "View listing →" | Unchanged |

`PriceCheckChip` gets the link as a prop from `ListingPrice`. Rename `AirbnbPriceField.svelte` → `ListingPriceField.svelte`. `create-vote/+page.svelte` has its own copy of the link field: change both.

## 5. Work packages

```
WP1 (shared client, sites) ─► WP2 (Novasol) ─► WP3 (Booking, unscrapable links) ─┐
WP4 (frontend) ──────────────────────────────────────────────────────────────────┴─► WP5 (integration) ─► WP6 (deploy)
```

One agent can do WP1–WP3 in order. WP4 touches only `frontend/` and can run in parallel in its own worktree. If subagents are used: **Sonnet only**. Branch: `feat/booking-novasol`. Rules and conventions: section 6 of `listing-availability-check.md`.

### WP1: Shared basis (behaviour unchanged, except 202)
- 4.1 without Novasol and Booking, 4.2. Replace both `isSameListing` copies.
- Tests: existing ones green; 202 is a block; a block status on a foreign host is not.

### WP2: Novasol
- `NovasolUrl`, 4.3, 4.4.
- Fixtures: the answers from 2.1, shortened.
- Tests, URL: every country domain, `/p/CLI137`, deep path, wrong slug, `novasol.evil.com` rejected, ISO `start` ignored, invalid day (`31-02-2027`), `nights=0`, guest aliases, no guests = 2 adults, same target for the same house on two domains.
- Tests, rules: taken, wrong arrival day, too short, overlap with a booking, beyond 12 months.
- Tests, checker against `ListingTestServer`: every row of 4.4 **with request count**, **no price when `isSaleable` is false**, DKK gives no price, blocked step 1 sends no step 2.
- Tests, parser: JSON-LD with string coordinates; the 404 page gives null.

### WP3: Booking and unscrapable links
- `BookingUrl`, 4.5.
- Tests: a Booking option is never queued or requested, its date change keeps the option intact, rescrape gives 400, no dot and `NOTHING_TO_CHECK`.

### WP4: Frontend
- 4.6, with Node tests for `listingSite.ts`, the three date formats (read, write, round trip, other parameters preserved), `checkTarget` and the price texts. Run them with `TZ=America/New_York` too.
- Existing tests to adapt: `listingDates.test.ts:49` and `:221` and `instantCheck.test.ts:134` use Booking and Novasol as *unsupported* sites. Use `example.com` there, and check that their Novasol links without a valid code still count as no listing.
- Afterwards `grep -rn "Airbnb" frontend/src --include=*.svelte` may only show type names, field names and the site list.

### WP5: Integration
- Run in parallel: `./gradlew spotlessCheck test -PskipFrontend` (needs Docker, which was off during planning) and, in `frontend/`, `npm run check`, `npm run build`, `node --test src/lib/*.test.ts`.
- App at desktop and mobile width: one option per website plus one unknown website, on all vote pages and both forms.
- One live run, at most five Novasol links: free, taken, wrong arrival day, no dates, missing house. Compare with the website. No loops.

### WP6: Deployment (owner's approval required)
- First send **one** `saleability` request and **one** page request from the production server. On 202 or 403: stop, set `AVAILABILITY_DISABLED_SITES=novasol`, report.
- No new variables in `saltybots-deploy`.
- Expected on the first run: existing Novasol options get their first check, one every 8–25 minutes.

## 6. Acceptance criteria

- [ ] Every option shows its correct website. No Booking or unknown link is called "Airbnb".
- [ ] Pasting a Novasol link with dates shows status and price within a few seconds and fills an empty price field.
- [ ] A taken Novasol house shows red and **no price**.
- [ ] Novasol prices are in EUR, also for a novasol.dk link.
- [ ] Novasol title, picture, rating and map position appear after saving, without invented values for a missing house.
- [ ] "Use the vacation dates in the link" produces working Novasol and Booking links.
- [ ] A Booking option can be saved, edited, located by hand and voted on, and causes no request to Booking.
- [ ] A block by Novasol pauses only Novasol, for checks and scrapes alike.
- [ ] Airbnb behaves exactly as before, apart from wording in the form.

## 7. Risks

- **Undocumented Novasol endpoints** can change. Dots then turn yellow. To find the new ones, open a house with dates and filter the network tab for `/api/pdp/`.
- **Production IP untested.** Novasol has a firewall too: `robots.txt` requested with curl's default user agent got a 403.
- **Automated access** may be restricted by Novasol's terms, as with Airbnb. The rule stands: little traffic, no evasion, a block means pause.

## 8. Possible follow-up

- Booking through the Demand API, if a partner contract ever exists.
- Warn when the group is larger than the house; Novasol's page has the capacity (`occupancy`).
