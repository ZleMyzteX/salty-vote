# Plan: listing availability check and vacation dates

Status: ready for implementation · Audience: a coordinating agent that hands work packages to subagents · Repo: `salty-vote`

## 1. Goal

1. A daily background job checks whether each option's Airbnb listing is **free on the dates in its link**. The UI shows the result as a small dot.
2. A vote can carry optional vacation dates. When a pasted link carries dates, they are compared with them.
3. Supporting another website means adding one class. The job can be switched off by configuration.

Not in scope: price tracking, notifications, a Novasol checker, guest-count limits.

## 2. Decisions (settled, do not re-open)

| Topic | Decision |
|---|---|
| Meaning of "available" | Free on the check-in and check-out dates **in the option's link**. A link without dates is only checked for existence. The vote's vacation dates are never used for the check. |
| Dot colours | **Green**: free, or online when the link has no dates. **Red**: booked, not bookable for these dates, or gone. **Yellow**: Airbnb could not be checked. **No dot**: unsupported site, not checked yet, link dates in the past, vote marked done, or feature off. |
| Vacation dates | Optional information about the trip. They have **no effect on the vote**: it never closes, locks, hides or stops being checked because of them. |
| Link dates differ from the vacation dates | Warn and offer a one-click fix. Never block saving. |

## 3. Findings

### Tested against airbnb.com on 2026-12-28 (from a home connection)

| Request | Result |
|---|---|
| Page of a nonexistent listing (`/rooms/1`) | HTTP 410 |
| Page of a live listing, with or without dates | HTTP 200 with JSON-LD. **No** booked/free information in the HTML |
| Calendar query, live listing | HTTP 200, 8 months of days in 44 KB, no cookies or browser needed |
| Calendar query, nonexistent listing | HTTP 200 with `errors[].extensions.errorType = "PERMISSION_DENIED"` |
| Calendar query with an outdated operation ID | HTTP 400, `error_type: "persisted_query_not_found"` |

### The calendar query

This is the request Airbnb's own listing page makes. It is undocumented and can change at any time.

```
GET https://www.airbnb.com/api/v3/StaysPdpAtomicAvailabilityCalendarV2Query/{operationId}
    ?operationName=StaysPdpAtomicAvailabilityCalendarV2Query&locale=en&currency=EUR
    &variables={"listingId":"<base64 of DemandStayListing:{roomId}>",
                "input":{"month":7,"year":2027,"count":1,"returnPropertyLevelCalendarIfApplicable":false}}
    &extensions={"persistedQuery":{"version":1,"sha256Hash":"{operationId}"}}
Header X-Airbnb-API-Key: d306zoyjsyarp7ifhu67rjxn52tv0t20   (public web key, in every page as "api_config":{"key":...})
operationId on 2026-12-28: 5243dc1d86e9862e69b2dde8ca0dbe7ae8e19134baa8d9272064cb5e183d93bd
```

The days are in `data.node.pdpAvailabilityCalendar.calendarMonths[].days[]`:

```json
{"calendarDate":"2027-07-06","available":true,"bookable":true,"availableForCheckin":true,"availableForCheckout":true,"minNights":3,"maxNights":90}
```

Observed around a booking from 18 May (minimum stay 3 nights):

| Day | available | availableForCheckin | availableForCheckout |
|---|---|---|---|
| 15 May | yes | yes | yes |
| 16 May | yes | **no** (fewer than 3 nights left) | yes |
| 18 May | **no** | no | **yes** |
| 19 May | no | no | no |

So the check-out day must be judged by `availableForCheckout`, never by `available`.

**Not verified:** requests from the production server's IP, how often the operation ID changes, how far ahead the calendar reaches (the page itself asks for up to 24 months), and the response for a listing that was removed or paused later.

### Existing patterns to reuse

| Pattern | Where |
|---|---|
| Batch job: thin `@Component` with `@Scheduled`, logic in a `@Service`, `now: Instant` as a parameter for tests | `scrape/LocationRetryScheduler.kt`, `scrape/service/LocationRetryService.kt` |
| One implementation per website, injected as a `List` and selected by URL | `scrape/scrapers/ScraperStrategy.kt`, `ScrapeService.scrape` |
| Airbnb URL recognition | `scrape/scrapers/AirbnbUrl.kt` |
| Page fetch, currently private to the scraper | `scrape/scrapers/AirbnbScraper.kt` |
| Properties class, plus `${ENV:default}` in prod | `location/TravelProperties.kt`, `application-prod.properties` |
| Per-option side table, read in one query and added to the enriched DTO | `V10__vote_option_location.sql`, `LocationService.getLocationsForOptions`, `VoteReadService` |
| DB tests with stubbed external services | `location/LocationTestSupport.kt` |

### Traps

1. **`ScrapeRetryScheduler` has no backoff.** Every option without scraped data is fetched every 5 minutes, up to 288 times a day. That is far more conspicuous than the new job, so WP3 fixes it.
2. **All `@Scheduled` methods share one thread** (Spring's default, no override here). Never sleep in a job to create jitter.
3. **`PUT /votes/airbnb/{voteId}` replaces every field.** The description editor calls it with a hand-built DTO, so dates handled there would be erased by each description edit. Vacation dates get their own endpoint.
4. **Any link change deletes the scraped data and scrapes again.** Adding dates to a link would trigger that needlessly. WP1 fixes it.
5. **Generated date types.** `LocalDate` becomes `format: date`, which `typescript-fetch` maps to a JS `Date` at UTC midnight. Format it in UTC, never with local getters.
6. `AirbnbUrl.toListingUrl` drops the dates by design, and the scraper relies on that. Read dates with a new function.
7. `voteOptions.data` is JSONB. Read the link with `VoteOptions.getAirbnbLink()`.

## 4. Design

### 4.1 Request behaviour towards Airbnb

- Each distinct listing and date range is checked about once a day. Options sharing both share one check.
- The next check is stored per option: `now + 24h ± 6h`, random. Restarts cause no burst.
- One check at a time, with a random 8–25 minute gap. Capacity is roughly 87 checks a day; log a warning if more are due.
- New options and changed links are first checked after a random 5–60 minutes, subject to the same gap.
- Normally one request per check, at most three (two before `listing-price-check.md` added the price query). Only the months needed. No images, no retry inside a run.
- On 403, 429 or 503, all checks for that site pause for 24–48 h, or for `Retry-After` if that is longer.
- Same user agent and headers as the existing scraper, through one shared client.

**Limits.** This keeps the traffic small and irregular, but cannot guarantee that Airbnb does not recognise it as automated. Airbnb's terms restrict automated access; the existing scraper already carries that risk, and an internal API raises it. Do **not** add proxy rotation, fingerprint spoofing or CAPTCHA solving. A block means back off and show yellow.

### 4.2 Data: `V11__listing_availability_and_vacation_dates.sql`

```sql
-- Information about the trip only; never affects the state of the vote
alter table votes
    add column vacation_start date null,
    add column vacation_end   date null,
    add constraint votes_vacation_dates check (
        (vacation_start is null and vacation_end is null)
        or (vacation_start is not null and vacation_end is not null and vacation_end > vacation_start)
    );

create table vote_option_availability
(
    vote_option_id bigint primary key references vote_options (id) on delete cascade,
    site           text        not null, -- AvailabilityChecker.site
    target         text        not null, -- listing and dates; a result only counts while the link still means this
    status         text        null,     -- AvailabilityStatus, null until the first check
    detail         text        null,     -- for logs and debugging, never shown to users
    checked_at     timestamptz null,
    next_check_at  timestamptz not null
);

create index vote_option_availability_next_check_idx on vote_option_availability (next_check_at);
```

### 4.3 Backend contract: package `er.codes.saltyvote.availability`

```kotlin
interface AvailabilityChecker {
    val site: String                       // stable id, e.g. "airbnb"
    val showUnreachable: Boolean get() = false // Airbnb: true. Others show no dot when unreachable
    /** Canonical listing plus dates, null = not this site or nothing to check (dates in the past). */
    fun targetOf(link: String, today: LocalDate): String?
    fun check(target: String): CheckResult // never throws for HTTP or network errors
}

enum class AvailabilityStatus { FREE, LISTED, BOOKED, NOT_BOOKABLE, GONE, UNREACHABLE }

sealed interface CheckResult {
    data class Checked(val status: AvailabilityStatus, val detail: String? = null) : CheckResult
    data class Blocked(val detail: String, val retryAfter: Duration?) : CheckResult // stored as UNREACHABLE
}
```

| Status | Meaning | Dot |
|---|---|---|
| `FREE` | Every night is free and the stay is allowed | green |
| `LISTED` | Listing is online, the link has no dates | green, tooltip says no dates were checked |
| `BOOKED` | At least one night is taken | red |
| `NOT_BOOKABLE` | Nights are free, but minimum/maximum stay or arrival/departure day rules it out | red, tooltip gives this reason |
| `GONE` | Listing no longer exists | red |
| `UNREACHABLE` | No reliable answer | yellow |

The Airbnb target is `https://www.airbnb.com/rooms/{id}?check_in=…&check_out=…`, so changed dates automatically mean a new check. A new website is one new `@Component`; the scheduler, database and UI stay unchanged.

```properties
# application.properties; prod uses ${AVAILABILITY_ENABLED:true}, ${AVAILABILITY_DISABLED_SITES:}
# and ${AVAILABILITY_AIRBNB_CALENDAR_OPERATION_ID:<default>}, ${AVAILABILITY_AIRBNB_API_KEY:<default>}
availability.enabled=true
availability.disabled-sites=
availability.airbnb.calendar-operation-id=5243dc1d86e9862e69b2dde8ca0dbe7ae8e19134baa8d9272064cb5e183d93bd
availability.airbnb.api-key=d306zoyjsyarp7ifhu67rjxn52tv0t20
```

Switched off (globally or per site) means no requests **and** no dots.

### 4.4 API

| Change | Detail |
|---|---|
| `VoteWithEnrichedAirbnbOptionsDto` | `+ vacationStart: LocalDate?`, `+ vacationEnd: LocalDate?` |
| `AirbnbVoteOptionEnrichedDto` | `+ availability: OptionAvailabilityDto?` with `status` and `checkedAt`. Null means no dot; the server decides |
| `CreateAirbnbVoteDto` | `+ vacationStart`, `+ vacationEnd`, default null, evaluated only on creation (like `communityVote`) |
| `PUT /api/v1/votes/airbnb/{voteId}/vacation-dates` | Body `VacationDatesDto { vacationStart, vacationEnd }`, both null clears. Creator only (403). 400 if only one is set or the end is not after the start |

### 4.5 Link dates in the form

The form needs feedback before saving, so the frontend parses links too: `frontend/src/lib/listingDates.ts`, one entry per website.

```ts
{ matches: (host) => ..., checkIn: "check_in", checkOut: "check_out" } // Airbnb
linkDates(url): { checkIn: string; checkOut: string } | null   // ISO strings, null if missing or invalid
withDates(url, dates): string                                  // keeps all other parameters
```

| Vote has vacation dates | Link has dates | Form behaviour |
|---|---|---|
| yes | same | Quiet confirmation "Dates match" |
| yes | different | Warning with both ranges, button "Use the vacation dates in the link" |
| yes | none | "Without dates, only the listing itself is checked", button "Add the vacation dates to the link" |
| no | yes | On the create page: button "Use these as the vacation dates". Elsewhere: nothing |
| no | none | Hint "Pick dates on Airbnb before copying the link to have availability checked" |
| any | unknown site | Nothing |

Saved options with differing dates show the warning as a small chip on the vote pages.

## 5. Coordination

```
WP0 ─► WP1 ─┬─► WP2 (Airbnb checker) ────┐
            ├─► WP3 (retry backoff) ─────┤
            ├─► WP4 (batch job) ─────────┼─► WP7 (integration + review) ─► WP8 (deploy)
            └─► WP5 (link dates) ─► WP6 (pages) ─┘
```

- WP2–WP5 run in parallel, each in its own git worktree from the WP1 commit. Merge in number order.
- Only WP1 changes the migration, jOOQ code, `openapi-doc.json` or `frontend/src/generated/`. A package needing a contract change reports back instead.
- No package edits files outside its list. Small unrelated findings go into the report.
- Give each subagent sections 2, 3, 4 and 6 plus its own package.
- Each report contains: commit SHA, files changed, commands run with results, open points.

| File | Owner |
|---|---|
| `db/migration/`, `jooq/`, OpenAPI, `generated/`, `vote/**`, `application*.properties`, contract types in `availability/` | WP1 |
| `scrape/scrapers/Airbnb*`, `availability/airbnb/` | WP2 |
| `scrape/ScrapeRetryScheduler.kt`, `ScrapeRetryService.kt`, `EnrichedVoteController.kt` | WP3 (after WP1) |
| `availability/` service and scheduler | WP4 |
| `listingDates.ts`, `OptionForm.svelte`, `create-vote/+page.svelte` | WP5 |
| `routes/vote/[id]`, `routes/votes/[id]/**`, new display components | WP6 |

## 6. Rules for every package

- `./gradlew spotlessApply`, then `./gradlew spotlessCheck test -PskipFrontend`. Frontend: `npm run check && npm run build` in `frontend/`.
- Tests need a running Docker daemon (Testcontainers). Tests never call live websites.
- KDoc on public types, comments explain *why*, `KotlinLogging`, `ResponseStatusException` for errors, backtick test names.
- Generated code is regenerated, never hand-edited.
- One logical change per commit, `feat:`/`fix:`/`test:` prefixes. No push or deploy without the owner's go-ahead.

## 7. Work packages

### WP0: Preparation (coordinator)

- Work on branch `feat/listing-availability`. It already contains the description editor in `votes/[id]/+page.svelte` that WP6 builds on.
- Make sure Docker is running (it was not during planning).
- Record the baseline results of the commands in section 6.

### WP1: Contract and data (blocks everything)

- Migration V11. Run `make dev`, start the app with the `dev` profile, then `./gradlew jooqCodegen`.
- Contract types, `AvailabilityProperties`, DTOs and properties (4.3, 4.4).
- `AvailabilityReadService.forOptions(vote, options): Map<Long, OptionAvailabilityDto>`: one query. Returns nothing when switched off, the vote is done, the status is null, or the stored target no longer matches the link. Applies `showUnreachable`. The vacation dates play no role.
- Vacation dates: creation, reading, and the new endpoint in `VoteManagementService`/`VoteCreationController`.
- `updateVoteOption`: if the new link leads to the same listing (`AirbnbUrl.toListingUrl` equal and not null), only update `source_url` and keep the scraped data, without a new scrape.
- Regenerate `openapi-doc.json` and the TypeScript client.
- Tests: date validation, creator-only, **`updateVote` leaves the dates untouched**, past vacation dates change nothing, a date-only link change keeps the scraped data, every "no dot" case above.

Done when: checks pass, and the generated client contains `availability`, `vacationStart` and `vacationEnd`.

### WP2: Airbnb checker

- Extract the page fetch from `AirbnbScraper` into `AirbnbPageClient` (status, final URL, headers, document). The scraper uses it with unchanged behaviour.
- `AirbnbUrl.stayDates(url)`: valid `check_in`/`check_out` pair or null. Host rules as in the rest of the object.
- `AirbnbCalendarClient`: the query from section 3, requesting the months from check-in to check-out.
- `AirbnbStayRules`: pure function `(days, checkIn, checkOut) -> AvailabilityStatus`, evaluated in this order:
  1. A needed day is missing from the calendar → `UNREACHABLE`
  2. Any night from check-in to the day before check-out has `available = false` → `BOOKED`
  3. Check-in day not `availableForCheckin`, check-out day not `availableForCheckout`, or nights outside the check-in day's `minNights`/`maxNights` → `NOT_BOOKABLE`
  4. Otherwise `FREE`
- `AirbnbAvailabilityChecker` combines them:

| Case | Action |
|---|---|
| Link with dates and a room ID | Calendar query |
| Link without dates | Page request: 404/410 → `GONE`, listing data found → `LISTED`, anything else → `UNREACHABLE` |
| Share link (`/l/…`, `/h/…`) | Page request, take the room ID and, if needed, the dates from the final URL. Then the calendar query if dates are known, otherwise as "without dates" |
| Calendar says `PERMISSION_DENIED` | Confirm with a page request: 404/410 → `GONE`, otherwise `UNREACHABLE` |
| `persisted_query_not_found` | `UNREACHABLE`, log an **error** naming the property to update. No further calendar calls until restart |
| 403, 429, 503 from either request | `Blocked`, with `Retry-After` if present |
| Timeout or unexpected answer | `UNREACHABLE`, logged with status |

- Tests: the calendar table from section 3 as fixture, each rule, a stay across two months and across New Year, check-out on another guest's arrival day is `FREE`, every row above against a local `HttpServer`. Existing scraper tests stay green.

### WP3: Backoff for failed scrapes

- `ScrapeRetryService` returns only entries that are due: 5 min after the first failure, doubling up to 24 h. Keep it in memory, as in `LocationRetryService`.
- The manual endpoint `/retry-failed-scrapes` still retries everything at once.
- Tests with a fixed clock: due and not due, cap, success resets, manual trigger ignores the backoff.

Done when: a permanently failing listing causes at most about 10 requests on its first day and one a day afterwards.

### WP4: Batch job

- `AvailabilityCheckService.checkNext(now: Instant)`:
  1. Create missing rows for options of votes that are not done, first check randomly in 5–60 minutes. Reset rows whose target changed. Drop rows without a target.
  2. Return if the random gap since the last check has not passed.
  3. Take the most overdue row, run its checker once, and store the result for all options with the same target.
  4. On `Blocked`, move `next_check_at` of all rows of that site. The other rows keep their last status.
- No transaction or DB connection is held during the request. Skip the write if the target changed meanwhile.
- `AvailabilityScheduler`: `@Scheduled(initialDelay = 5, fixedDelay = 1, timeUnit = MINUTES)`, with `@ConditionalOnProperty` on `availability.enabled`. Most ticks do nothing.
- Inject the random source so tests are deterministic.
- Tests with a stub checker: jitter bounds, gap, shared target gives one check, blocked site pauses, changed dates cause a new check, done votes skipped, **votes with past vacation dates still checked**, disabled site, a throwing checker does not stop the job.

### WP5: Smart link input

- `listingDates.ts` (4.5) without `$lib` imports. Match hosts exactly like `AirbnbUrl.HOST`, so `airbnb.evil.com` is rejected.
- Pass the vacation dates to `OptionForm.svelte` as an optional prop and show the behaviour table from 4.5.
- `create-vote/+page.svelte`: two optional date inputs labelled "Vacation dates (optional)", and the same hints per option.
- Keep `Date` ↔ ISO conversion in one helper, in UTC.
- Test with Node's built-in runner (`node --test`), no new dependency: country domains, invalid or reversed dates, only one date, other parameters preserved. Run it with `TZ=America/New_York` too.

### WP6: Vote pages (after WP5)

- `ListingStatusDot.svelte`: about 10 px, with `title` and `aria-label` such as "Booked for 3–10 Jul · checked 28 Dec". Colour is never the only signal: red also gets a short text ("Booked", "Not bookable for these dates", "No longer on Airbnb").
- Place it next to the option title in `votes/[id]`, both lists in `vote/[id]`, `results` and `analysis`.
- Show the vacation dates in both vote headers as plain information, without countdown or "expired" state. The creator can edit or clear them on `votes/[id]`.
- Pass the dates to every `OptionForm` and add the mismatch chip.

### WP7: Integration and review (fresh agent)

- Merge, run all checks, review the diff against this plan.
- Run the app and insert one row per status by hand. Check desktop and mobile width on all four pages.
- Edit a vote's description and confirm the vacation dates survive.
- Start with `AVAILABILITY_ENABLED=false`: no requests, no dots.
- One live run with four links: free dates, booked dates, no dates, and `/rooms/1` with dates. Compare with what airbnb.com shows. No loops against Airbnb.

### WP8: Deployment (coordinator, owner's approval required)

- `saltybots-deploy/docker-compose.yml`, service `salty-vote`: pass through the four `AVAILABILITY_*` variables, each with its default. This is a separate git repo.
- Follow "Later updates" in `onboarding.md`, uploading the compose file first. Its "What NOT to run" list applies.
- First verify **one** calendar query from the server. If its IP is blocked, stop and report; do not work around it.
- After a day, check the logs for blocks and `persisted_query_not_found`.

## 8. Acceptance criteria

- [ ] Within about a day, a listing booked on the link's dates shows red and a free one green.
- [ ] Changing the dates in a link leads to a new check, normally within about an hour, without re-scraping the listing.
- [ ] A link without dates shows green while the listing is online, and the tooltip says that no dates were checked.
- [ ] A blocked or broken check shows yellow, never red or green.
- [ ] Vacation dates in the past do not close, hide or change a vote.
- [ ] Booking.com, Novasol and other links show no dot and cause no availability request.
- [ ] A restart causes no burst. After a 403 or 429, no availability check goes to that site for at least 24 h.
- [ ] A test-only checker for a fictional site works without changing the job, database or UI.
- [ ] One environment variable switches the feature off.
- [ ] A link with different dates shows a warning, can be fixed with one click, and can still be saved.
- [ ] All checks in section 6 pass.

## 9. Known maintenance cost

When Airbnb ships a new calendar query, the operation ID can become invalid. Dated Airbnb links then turn yellow until the ID is updated through its environment variable. To find the new one: open a listing in a browser and look for `StaysPdpAtomicAvailabilityCalendarV2Query` in the network tab. If this happens often, read the ID automatically from Airbnb's script files as a follow-up; that costs about four extra requests per lookup.
