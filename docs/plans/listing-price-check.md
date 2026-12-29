# Plan: listing price check

Status: ready for implementation · Audience: a coordinating agent that hands work packages to subagents · Builds on `listing-availability-check.md` · Repo: `salty-vote`

## 1. Goal

The daily availability check also reads what Airbnb charges for the stay in the link. The vote pages show when that differs from the "Airbnb Price" someone entered.

The same check also runs **instantly when someone pastes a link** into the option form, and fills in the price.

Not in scope: price history, notifications, correcting the entered price automatically, checking "Total Price Per Person", other websites.

## 2. Decisions

Settled by the owner on 2026-12-29, do not re-open.

| Topic | Decision |
|---|---|
| "Airbnb Price (€)" | Only what Airbnb charges for the stay in the link, including its taxes and fees. No travel or other costs; those belong in "Total Price Per Person", which is never compared. The label stays. |
| Number of guests | From the link (`adults`, `children`, `infants`, `pets`). Without it, show Airbnb's price for 1 guest, but no verdict. Votes get no group size. |
| Instant check | Allowed when a link is pasted, outside the irregular schedule. There are 10–12 users. **Not getting blocked by Airbnb comes first**: a pause always applies here too. |
| Dot | Keeps its meaning. A price problem never changes its colour. |
| Entered price differs | Amber chip next to the price. Nothing is blocked or overwritten. |
| Tolerance | Equal if the difference is at most €2 or 2 %, whichever is larger. Covers Airbnb's rounding and, for listings priced in another currency, small exchange rate changes. |
| No price entered (0) | Show Airbnb's price as information. |
| Entered price equals the price per night | Neutral note instead of a warning, because older entries may be per night. |

## 3. Findings

Tested against airbnb.com on 2026-12-29 from a home connection, with the app's user agent and API key and without cookies.

| Source | Price? |
|---|---|
| Listing page HTML, with dates and guests in the URL | **No.** The booking box is an empty placeholder |
| Calendar query used today | **No** price fields in the answer |
| `StaysPdpBookItQuery`, sent by the listing page to fill the booking box | **Yes**: total, breakdown and availability in 0.6–3 KB, about 0.5 s |
| Search results page | Yes, but about 196 KB, and a given listing need not appear in it |

### The query

Undocumented, like the calendar query, and it can change at any time.

```
GET https://www.airbnb.com/api/v3/StaysPdpBookItQuery/{operationId}
    ?operationName=StaysPdpBookItQuery&locale=en&currency=EUR&variables=…&extensions=… (persistedQuery, as for the calendar)
Header X-Airbnb-API-Key: same key as the calendar
operationId on 2026-12-29: dd6194802b0b46e031bb011b401ca00809ba59c87d378c63cea551c93f72adc3
```

Variables that worked:

```json
{"id":"<base64 of DemandStayListing:{roomId}>",
 "dateRange":{"startDate":"2027-07-05","endDate":"2027-07-10"},
 "guestCounts":{"numberOfAdults":2,"numberOfChildren":2},
 "includePdpMigrationBookItSidebarFragment":true,
 "includePdpMigrationBookItCalendarSheetFragment":false,"includePdpMigrationBookItFloatingFooterFragment":false,
 "includePdpMigrationBookItNavFragment":false,"includeGalleryBookItCtaFragment":false,
 "includeGalleryBookItCalendarSheetFragment":false,"includeOverviewMerchandisingTipsFragment":false,
 "includeStaysPdpPriceHeatmapFragment":false,"logEntityPricingViewEvent":false,"p3ImpressionId":"",
 "targetPromotion":null,"priceHeatmapDateRange":null,"selectedCancellationPolicyId":null,"causeId":null,
 "selectedGuestOptionId":null,"selectedBookableOptionId":null,"federatedSearchId":null,"interactionType":null}
```

Everything needed is in `data.node.pdpPresentation.bookIt`:

- `availability`: `isAvailable`, `unavailabilityReason`, `unavailabilityMessage`
- Exact total: in `productItemDetail.explanationData.priceDetails[].items[]`, the item with `__typename = "HighlightExplanationLineItem"`, field `priceString` (`"€1,047.20"`)
- Rounded total: `structuredDisplayPrice.primaryLine.price` (`"€1,048"`)

### Observed answers

| Case | Answer |
|---|---|
| Same stay, 1 adult / no guests given | €785 |
| Same stay, 4 adults, or 2 adults and 2 children | **€1,005** (28 % more) |
| Listing with taxes | €952.00 + €95.20 taxes = €1,047.20, headline €1,048 |
| Long stay discount | €665.00 − €31.25 = €633.75 |
| Dates taken | `isAvailable=false`, reason `DATE`, "Those dates are not available", no price |
| Stay too short | `isAvailable=false`, reason `DATE`, "Minimum stay is 5 nights", no price |
| 16 guests, 4 allowed | `isAvailable=false`, reason `GUEST`, "Maximum number of guests is 4", no price |
| Pet, not allowed | `isAvailable=false`, reason `OTHER`, no price |
| Nonexistent listing | HTTP 200, `errorType = "PERMISSION_DENIED"`, as for the calendar |

`DATE` covers both "booked" and "stay not allowed", and only the display text tells them apart. So the calendar query stays the source for the red states.

**Not verified:** requests from the production server (IP and country may matter for blocks and prices), the answer for an outdated operation ID (presumably as for the calendar), how often the ID changes, crossed-out promotion prices, hotel-type listings (`PropertyBookIt`), and how the legacy `guests` link parameter is interpreted.

## 4. Design

### 4.1 Combined check

For a link with dates, ask the booking box **first**. Only a clear "yes" ends the check; anything else continues with today's logic.

| Booking box answer | Next step | Requests in total |
|---|---|---|
| `isAvailable = true` | `FREE` plus price. A missing or unreadable price is logged, the status stands | 1 (today 1) |
| `isAvailable = false` | Calendar query decides, no price | 2 (today 1) |
| `PERMISSION_DENIED` | Page request, as today after a denied calendar | 2 (today 2) |
| Outdated operation ID, timeout, unexpected answer | Calendar query decides, no price | 2 |
| 403, 429, 503 | `Blocked`, stop at once | 1 |

- Share links need one more request, as today. The limit becomes three requests per check; update the KDoc and the older plan, which say two.
- An outdated ID is logged once as an error naming the property, and price requests stop until restart. Dots keep working.
- Links without dates have no price. Nothing changes for them.
- Scheduling, gaps, pauses and capacity stay as they are.

### 4.2 Instant check

`POST /api/v1/listings/check`, body `{ "link": "…" }`, for every logged-in user. POST, because it causes a request to Airbnb.

```kotlin
data class ListingCheckDto(val outcome: ListingCheckOutcome, val availability: OptionAvailabilityDto? = null)
enum class ListingCheckOutcome { CHECKED, NOTHING_TO_CHECK, NOT_NOW }
```

Always 200 for these outcomes. `NOTHING_TO_CHECK`: unsupported site, past dates, **no dates in the link** (the scrape on saving covers existence), or feature off. `NOT_NOW`: the site is paused, or a limit below is reached. The saved option is then checked by the job as usual.

Server side, in this order:

1. Reuse a result for the same target that is at most 1 hour old, from memory or the table. No request.
2. During a pause of the site: `NOT_NOW`, no request.
3. One instant check per site at a time, at least 3 seconds apart; callers wait up to 10 seconds, then `NOT_NOW`. Simultaneous calls for the same target share one check.
4. At most 30 instant checks per site and hour, counted in memory. This only stops a bug or a loop; normal use stays far below.
5. Run the same `checker.check(target)` as the job.

Consequences:

- A **block** found here pauses the job as well, and the other way round, including after a restart. If there is no row of the site to carry the marker, the pause lives in memory only.
- After an instant check, the job's gap restarts, so both never fire back to back.
- Saving the option takes over a result from the last hour: the dot appears at once and the next check follows after 18–30 hours. `UNREACHABLE` is not taken over.
- `AvailabilityCheckService` is documented as **not thread-safe** and only used by the scheduler. This changes: protect its state and transactions with one lock, and never hold the lock or a DB connection during a request to Airbnb. Update the class comment.

### 4.3 Guests are part of the target

`AirbnbUrl.guests(url)` reads the four parameters, ignoring invalid or absurd values. The canonical target becomes `…/rooms/{id}?check_in=…&check_out=…&adults=4&children=2`, with zero or missing values left out.

- Changing the guests in a link causes a new check. Links differing only in guests no longer share one.
- **On the first run after deployment**, options whose link contains guests lose their dot until they are checked again, one every 8–25 minutes.
- The entered price is **not** part of the target. It is compared on display, so correcting it takes effect at once and without a request.

### 4.4 Data: `V12__listing_price.sql`

```sql
alter table vote_option_availability
    add column price_total  numeric(10, 2) null, -- EUR, whole stay including taxes; null if unknown
    add column price_guests integer        null, -- adults and children, null if the link does not say
    add column price_nights integer        null;
```

Guests and nights are stored because share links reveal them only during the check.

### 4.5 Contract

```kotlin
data class StayPrice(val total: BigDecimal, val guests: Int?, val nights: Int)

data class Checked(val status: AvailabilityStatus, val detail: String? = null, val price: StayPrice? = null)

data class OptionAvailabilityDto(val status: …, val checkedAt: …, val price: StayPriceDto? = null)
```

`AvailabilityCheckService` must treat the price like the status in all three places: reset on a changed target, copied in `reuseResults`, written in `store`. Other websites return no price and need no change.

```properties
availability.airbnb.price-operation-id=dd6194802b0b46e031bb011b401ca00809ba59c87d378c63cea551c93f72adc3
# prod: ${AVAILABILITY_AIRBNB_PRICE_OPERATION_ID:<default>}; empty switches only the price check off
```

### 4.6 Display

`frontend/src/lib/priceCheck.ts` is a pure function `(entered, price) -> verdict`; `PriceCheckChip.svelte` renders it.

| Situation, first match wins | Shown next to the entered price |
|---|---|
| No price from Airbnb | Nothing |
| Nothing entered | "Airbnb: €1,005 for 4 guests" |
| Guests unknown | Neutral "Airbnb: €785 for 1 guest", tooltip: add guests to the link to compare |
| Within tolerance | "✓", tooltip with price, guests and check date |
| Entered matches total ÷ nights | Neutral "per night, €1,005 in total" |
| Otherwise | Amber "Airbnb: €1,005 (+€220)" |

**Option form** (add, edit and create page):

- Checks about 0.8 s after the link last changed, only if its target-relevant parts (listing, dates, guests) changed and it has dates. Never on opening the form, and never twice for the same link in a form.
- Shows "Checking on Airbnb…", then the status and price. An answer for an older link is dropped.
- Fills "Airbnb Price" only if guests are known and the field is empty or still holds an automatically filled value. A price typed by hand is never overwritten; a button "Use Airbnb's price (€1,005)" appears instead.
- If the link has dates but no guests: "Airbnb: €785 for 1 guest. Pick the guests on Airbnb before copying the link."
- `NOT_NOW`, errors and timeouts show "Will be checked later". **Saving never waits for the check.**
- Help text at the price: "What Airbnb charges for the stay, without travel".

## 5. Work packages

Rules, checks and test conventions: section 6 of `listing-availability-check.md`.

```
WP0 ─► WP1 ─┬─► WP2 (Airbnb price) ───┐
            ├─► WP3 (instant check) ──┼─► WP5 (integration + review) ─► WP6 (deploy)
            └─► WP4 (frontend) ───────┘
                 ▲ also needs the committed UI refresh
```

| WP | Content | Owns |
|---|---|---|
| 0 | Branch, baseline results, UI refresh status (coordinator) | – |
| 1 | V12, jOOQ, contract types, properties, price in `AvailabilityCheckService` and `AvailabilityReadService`, endpoint with a placeholder answer `NOT_NOW`, OpenAPI and TypeScript client | migrations, `jooq/`, `generated/`, `application*.properties`, DTOs |
| 2 | `AirbnbUrl.guests`, target with guests, `AirbnbPriceClient`, new order in `AirbnbAvailabilityChecker` | `scrape/scrapers/AirbnbUrl.kt`, `availability/airbnb/` |
| 3 | Instant check (4.2) behind the endpoint | the other files in `availability/`, after WP1 |
| 4 | `priceCheck.ts` with Node tests, price chip, instant check in the form | `frontend/src/` except `generated/` |
| 5 | Integration and review by a fresh agent, live comparison | – |
| 6 | Deployment, owner's approval required | `saltybots-deploy` (separate repo) |

- WP2–WP4 run in parallel, each in its own git worktree from the WP1 commit. Merge in number order.
- Only WP1 changes the contract. A package needing a contract change reports back instead.

**WP0 details**

- Backend base: `origin/main` at `d811dab` or later. The local `main` is 30 commits behind it.
- On 2026-12-29 the main checkout held a large **uncommitted** UI refresh on `feat/ui-refresh`, made by another session. Never commit, stash, reset or move it. Work in separate worktrees.
- This plan is itself uncommitted there. Copy it into the first commit of the new branch.
- Docker must run for the tests (Testcontainers). It was not running on 2026-12-29.

**WP2 details**

- The query parameters and "outdated" handling are the same as in `AirbnbCalendarClient`; share them instead of copying.
- Parse the exact total, falling back to the headline. Accept only a leading `€` and the English number format, otherwise treat the price as unknown. Never guess.
- Fixtures: the answers in section 3. Tests: every row of 4.1 including the request count, blocked price query sends no calendar query, outdated ID still gives a dot, taxes, discount, unreadable price.
- `links with the same meaning have the same target` currently expects `adults` to be dropped and must change.

**WP3 details**

- Tests with a stub checker and a fixed clock: reuse within an hour, shared simultaneous calls, spacing, hourly limit, no request during a pause, a block pauses the job and vice versa, saving takes over the result but not `UNREACHABLE`, no lock or connection held during the request, a throwing checker gives `UNREACHABLE`.
- All existing tests of the job stay green.

**WP4 details**

- `create-vote/+page.svelte` has its own copy of the price input; change both.
- Test the debounce, outdated answers and the never-overwrite rule as pure functions where possible.
- Start only after the UI refresh on `feat/ui-refresh` is committed. It moves the price display into shared components (`lib/listing/ListingFacts.svelte`, in progress on 2026-12-29), so the chip should then need one place instead of four pages.

**WP5 details**

- Merge, run all checks, review the diff against this plan, and try form and vote pages in the running app at desktop and mobile width.
- One live run with at most four links (free, booked, no guests, no dates), compared with airbnb.com. No loops against Airbnb.

**WP6 details**

- First send **one** price query from the production server and compare it with a browser. If it is blocked, stop and report.
- `saltybots-deploy/docker-compose.yml` (separate repo): pass through `AVAILABILITY_AIRBNB_PRICE_OPERATION_ID`. Use `${VAR-default}` there, not `${VAR:-default}`, or an empty value cannot switch it off.

## 6. Acceptance criteria

- [ ] A free listing with dates and guests in the link shows whether the entered price is right, normally within a day.
- [ ] Taxes and discounts are included; rounding causes no warning.
- [ ] A link without guests never causes a warning.
- [ ] Correcting the entered price removes the warning without a new request.
- [ ] If the price query breaks, the dots still work, without prices.
- [ ] Pasting a link with dates and guests fills an empty price field within a few seconds and never overwrites a typed price.
- [ ] Saving that option shows the dot at once, without a second check.
- [ ] During a pause, neither the job nor pasting causes an availability or price request.
- [ ] A slow or failing Airbnb never delays saving.
- [ ] A free listing costs one request per check, as today. No check sends more than three.
- [ ] An empty operation ID switches off only the price check.

## 7. Risks

- **One more undocumented query.** Its ID can expire independently of the calendar's. Prices then disappear until the variable is updated. Find the new ID in the network tab as `StaysPdpBookItQuery`, or in the listing page's `PdpPlatformRoute` script.
- **Blocks.** Instant checks come at human times and in small numbers, which looks natural, but all users share the server's IP. Airbnb's terms restrict automated access, and nothing can rule out a block. The rule stands: no evasion, a block means pause.
- **Prices are a snapshot** for a logged-out visitor. Coupons or member prices of the person booking are not included.

## 8. Possible follow-up

- **Too many guests.** Airbnb reports this, but the dot stays green because the dates are free. A text such as "Maximum 4 guests" would be useful.
