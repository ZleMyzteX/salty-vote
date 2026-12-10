# Plan: listing map with travel estimates from Vienna

Status: ready for implementation · Branch: `claude/world-map-rental-listings-12758w`

## 1. Goal

Show every vote option (rental listing) on a map, with the distance and estimated travel time from Vienna,
so voters can see at a glance how far each candidate is.

- Location comes from the listing page metadata we already fetch (Airbnb, Novasol) where it is present.
- When no location can be extracted, or it is wrong, any user who may edit the option sets it by hand:
  type a city/address (geocoded) or click/drag a pin on the map. A manual location always wins and is never
  overwritten by a re-scrape.
- No new scraping targets and no new requests to listing sites. Location extraction reuses the HTML the
  existing scrapers already download.

### Decisions already made (do not re-open)

| Topic | Decision | Reason |
|---|---|---|
| Airbnb / Booking / Novasol APIs | **Not used.** | Airbnb has no public API (partner-only). Booking.com's Demand API requires an approved affiliate/partner account. Novasol (Awaze) has no public API. (General knowledge, not verified against current partner terms.) |
| Booking.com | Links accepted (already true: `validateListingLink` allows non-Airbnb links), **no scraper**. Location is manual only. | Booking blocks automated clients aggressively and its terms forbid scraping. Adding one would be a new scraping target. |
| Map library | Leaflet 1.9 + OpenStreetMap raster tiles | ~40 KB, BSD-2, no API key, works with `ssr = false` SPA. MapLibre is heavier and needs a vector tile source. |
| Geocoding | Nominatim (OSM), server-side, cached | Free, no key. Usage policy: ≤ 1 req/s, identifying `User-Agent`, results must be cached. |
| Routing (drive time) | OSRM HTTP API, server-side, cached, provider behind an interface | Free demo server for low volume; swap to OpenRouteService (free key) or self-hosted OSRM via config without code changes. |
| Straight-line distance | Computed on the client (haversine), always shown | Works even when routing fails (islands, flights). |
| Origin | Configurable, default Vienna (48.2082, 16.3738) | Avoids hardcoding; allows a per-vote origin later. |
| Scope of maps | (a) map on each vote page, (b) a global `/map` page with all options of all votes | "Every apartment in the running" = options of the current vote; the global map is cheap once (a) exists. |
| Existing `travelTime` / `country` fields | Kept as user input. Computed values are shown **next to** them; the form offers "use estimate" buttons. Never silently overwritten. | They hold human judgement (e.g. flight + transfer) that a car route cannot know. |

## 2. Repository conventions the work must follow

There is no CLAUDE.md; these come from the build files and existing code. Check each before opening the PR.

- **Formatting:** `./gradlew spotlessApply` then `./gradlew spotlessCheck` must pass.
  ktlint for `**/*.kt` and `*.gradle.kts`, prettier for `frontend/src/**/*.ts`, `frontend/*.css`, YAML.
  `.editorconfig`: 4-space indent, 120 columns.
- **Frontend checks:** `cd frontend && npm run check` (svelte-check) and `npm run build` must pass.
- **Kotlin style** (match `scrape/` and `vote/`):
  - Package-by-feature under `er.codes.saltyvote.<feature>/{controller,service,model,...}`.
  - `private val log = KotlinLogging.logger { }`; log with lambdas.
  - Errors: `ResponseStatusException(HttpStatus.X, "message")` (handled in `GlobalExceptionHandler`).
  - Async work: Spring events + `@Async("scrapeTaskExecutor")` `@EventListener` (see `ScrapeEventHandler`).
  - Pure parsing in `object`s with no Spring dependencies (see `AirbnbListingParser`, `AirbnbUrl`) so it is
    unit-testable with inline HTML.
  - Comments say *why*, not what. KDoc on public types.
  - Config via `@ConfigurationProperties` classes (see `ScrapeStorageProperties`), defaults in
    `application.properties`, env overrides in `application-prod.properties` (`${ENV_VAR:default}` pattern).
- **Database:** new Flyway migration `src/main/resources/db/migration/V10__vote_option_location.sql`
  (next free number; lowercase SQL, same style as `V4`/`V9`). Never edit an applied migration.
- **jOOQ:** generated code is committed in `src/main/kotlin/er/codes/saltyvote/jooq/`. Regenerate after the
  migration: `make dev`, start the app once with the `dev` profile so Flyway migrates, then
  `./gradlew jooqCodegen`. Commit the generated files; do not hand-edit them.
- **OpenAPI client:** `src/main/resources/openapi-doc.json` and `frontend/src/generated/` are committed.
  After backend API changes: run the app (dev profile), save `http://localhost:8080/v3/api-docs` to
  `openapi-doc.json` (pretty-printed like the existing file), then `./gradlew openApiGenerate`. Use the
  generated client through `$lib/apiHelpers.ts` (add a `getXxxApi()` factory there), never raw `fetch`.
- **Svelte:** components in `frontend/src/lib/`, logic in plain `.ts` modules next to them (see
  `optionForm.ts`). Match the style of the file you edit (existing components use `export let`; the layout
  uses runes). Tailwind classes in the existing dark gradient style.
- **Tests:** JUnit 5 + `kotlin.test`, backtick test names, inline HTML fixtures, `@ParameterizedTest` for
  URL/input tables (see `AirbnbListingParserTest`, `AirbnbUrlTest`). HTTP clients are tested with a local
  mock server or a stubbed interface, never against live services.
- **Commits:** conventional prefixes (`feat:`, `fix:`, `chore:`, `test:`), one logical change each.
- **Secrets / external calls:** no keys in the repo. Outbound `User-Agent` identifies the app
  (`salty-vote/<version> (+https://vote.saltybots.com)`), not a fake browser string. No user data other than
  the place query and coordinates leaves the server.

## 3. Data model

### Migration `V10__vote_option_location.sql`

```sql
create type location_source as enum ('SCRAPED', 'GEOCODED', 'MANUAL_PIN');

create table vote_option_location
(
    vote_option_id     bigint primary key references vote_options (id) on delete cascade,
    latitude           double precision not null check (latitude between -90 and 90),
    longitude          double precision not null check (longitude between -180 and 180),
    city               text             null,
    country_code       char(2)          null, -- ISO 3166-1 alpha-2, uppercase
    display_name       text             null, -- what the user typed or the geocoder returned
    source             location_source  not null,
    approximate        boolean          not null default false, -- Airbnb shifts pins by a few hundred metres
    -- route cache, null until computed or when no route exists (e.g. island without ferry data)
    origin_latitude    double precision null,
    origin_longitude   double precision null,
    route_distance_m   integer          null,
    route_duration_s   integer          null,
    route_provider     text             null,
    route_status       text             null, -- OK | NO_ROUTE | ERROR
    routed_at          timestamptz      null,
    updated_by         uuid             null references users (uuid),
    updated_at         timestamptz      not null default now()
);
```

Why a separate table and not the `vote_options.data` JSONB or `vote_option_external_data`:
- `vote_option_external_data` is deleted and re-inserted on every scrape (`ScrapeService.replaceExternalData`),
  which would wipe manual locations.
- Columns can be queried and constrained; the route cache is updated independently of the option form.

Precedence rule (enforced in one place, `LocationService.upsertScraped`):
`MANUAL_PIN` and `GEOCODED` (user actions) are never replaced by `SCRAPED`. A user action always replaces
whatever is there. Deleting the manual location falls back to nothing; the next re-scrape may fill it again.

### Config `travel.*`

```properties
# application.properties
travel.origin.name=Vienna
travel.origin.latitude=48.2082
travel.origin.longitude=16.3738
travel.geocoding.base-url=https://nominatim.openstreetmap.org
travel.routing.provider=osrm
travel.routing.base-url=https://router.project-osrm.org
travel.http.user-agent=salty-vote/0.0.1 (+https://vote.saltybots.com)
```

`application-prod.properties`: same keys as `${TRAVEL_...:default}` so the server can point at a
self-hosted OSRM or ORS later. Add `TravelProperties` (`@ConfigurationProperties("travel")`).

## 4. Backend work

New feature package `er.codes.saltyvote.location`:

```
location/
  LocationProperties.kt            @ConfigurationProperties("travel")
  model/LocationDtos.kt            OptionLocationDto, SetLocationDto, GeocodeResultDto, TravelOriginDto
  model/LocationChangedEvent.kt    (voteOptionId)
  geo/Haversine.kt                 object, pure function
  geocoding/Geocoder.kt            interface
  geocoding/NominatimGeocoder.kt   RestClient, 1 req/s throttle, bounded in-memory cache
  routing/RoutingProvider.kt       interface: route(from, to): RouteResult
  routing/OsrmRoutingProvider.kt
  service/LocationService.kt       upserts, precedence, reads
  service/RouteService.kt          compute + store route, origin-change recompute
  RouteEventHandler.kt             @Async @EventListener(LocationChangedEvent)
  RouteRefreshScheduler.kt         @Scheduled: rows with null route, ERROR older than 1h, or origin != config
  controller/LocationController.kt
```

### 4.1 Location from listing metadata (no extra requests)

1. Extend `ScrapedData` with nullable fields (defaults `null`, so `NovasolScraper` and existing tests compile):
   `latitude: Double? = null, longitude: Double? = null, city: String? = null, countryCode: String? = null`.
2. `AirbnbListingParser`:
   - JSON-LD: read `latitude`/`longitude` (top level or `geo.latitude`/`geo.longitude`) and
     `address.addressLocality` / `address.addressCountry` if present.
     **Verify first:** fetch one real listing once, check which JSON-LD fields Airbnb currently emits, and write the
     result in the PR description. Build the test fixtures by hand from that; do not commit the real page. If coordinates are absent, only the city
     will be extracted.
   - OpenGraph fallback for the city: `og:title` is `"<type> · <locality> · ★<rating> · …"` (see the existing
     test fixture: `Villa · Medveja · ★4,9 · 5 Schlafzimmer`). Take the second `·`-separated segment when it
     does not start with `★`. City only; no coordinates.
   - Mark `approximate = true` for Airbnb coordinates.
3. `NovasolScraper`: read JSON-LD (`geo`, `address`) from the same document if present; otherwise nothing.
   Do not add selectors for scraping visible text.
4. `ScrapeService.scrape`: after `replaceExternalData`, call `locationService.upsertScraped(optionId, data)`:
   - coordinates present → store as `SCRAPED`;
   - only a city → geocode `"<city>, <country>"` via `Geocoder` and store as `SCRAPED` (the source is the
     listing, the coordinates are a city centroid; set `approximate = true`);
   - nothing → leave the row absent. The UI then shows "Location unknown – set it".
   - Respect precedence; publish `LocationChangedEvent` only when the row changed.
5. Tests: extend `AirbnbListingParserTest` (JSON-LD with geo/address, OG title city, rating-only title
   yields no city, malformed geo ignored). New `NovasolListingParser` test only if a parser object is
   extracted.

### 4.2 Manual location

Endpoints (all under `/api/v1/votes/{voteId}/options/{optionId}/location`, authenticated; edit rights via
`VoteCollaboratorService.canEditOption`, same as option editing):

| Method | Body | Effect |
|---|---|---|
| `GET` | – | `OptionLocationDto` or 404 |
| `PUT` | `SetLocationDto { latitude, longitude, city?, countryCode?, displayName? , source: GEOCODED \| MANUAL_PIN }` | Upsert, validates ranges and ISO code, publishes `LocationChangedEvent`, returns DTO |
| `DELETE` | – | Removes the location |

Plus:

| Method | Path | Effect |
|---|---|---|
| `GET` | `/api/v1/geocode?q=...` | Proxies Nominatim, returns up to 5 `GeocodeResultDto { displayName, latitude, longitude, city, countryCode }`. Rejects `q` shorter than 2 or longer than 200 chars. Results cached in memory (key = normalised query, max 1000 entries, 30-day TTL); losing the cache on restart is acceptable at this volume. |
| `GET` | `/api/v1/travel/origin` | `TravelOriginDto { name, latitude, longitude }` from config |

Why the geocoder is proxied rather than called from the browser: one place enforces Nominatim's 1 req/s and
caching rules, sets the identifying User-Agent, and keeps the frontend free of third-party calls.

Rate limiting: a single shared `Semaphore`/timestamp throttle in `NominatimGeocoder` (≥ 1100 ms between
calls). The frontend debounces input by 500 ms and only queries on explicit "Search" or Enter.

### 4.3 Routing and travel time

- `RouteService.compute(optionId)`: loads location + configured origin, calls `RoutingProvider.route`,
  stores distance/duration/provider/status/origin/`routed_at`.
- OSRM call: `GET {base}/route/v1/driving/{lon1},{lat1};{lon2},{lat2}?overview=false` →
  `routes[0].distance` (m), `routes[0].duration` (s). `code == "NoRoute"` → `NO_ROUTE`. Timeouts 10 s,
  errors → `ERROR`, retried by the scheduler.
- Triggered by `LocationChangedEvent` (async, `scrapeTaskExecutor`).
- `RouteRefreshScheduler` (every 10 min, reuse the existing `@EnableScheduling`): recompute rows where the
  route is null, `ERROR` and older than 1 h, or the stored origin differs from config. Process at most 20
  rows per run, sequentially (public OSRM fair use).
- No "with breaks" heuristic in the API. If wanted, the frontend may show it, labelled as an estimate.

### 4.4 Reading the data

- Add `location: OptionLocationDto?` to `AirbnbVoteOptionEnrichedDto` and fill it in
  `VoteReadService.getEnrichedAirbnbVoteById` with **one** query for all options of the vote
  (`fetchByVoteOptionId(*ids)` / jOOQ `where vote_option_id in`), not one per option.
- `OptionLocationDto`: `latitude, longitude, city, countryCode, displayName, source, approximate,
  straightLineKm` (server-computed haversine to origin, so lists can sort without the map),
  `routeDistanceKm, routeDurationMinutes, routeStatus`.
- Global map: `GET /api/v1/map/options` → list of `{ voteId, voteTitle, optionId, label, done, location }`
  for options that have a location, across all votes the caller can list (`VoteReadService.getAllVotes`
  semantics: every authenticated user). One join query.

### 4.5 Backend tests

- `HaversineTest`: Vienna (48.2082, 16.3738) → Medveja (45.27, 14.27) ≈ 365 km (±10 km), same point = 0, antimeridian case.
- `LocationServiceTest` (unit, DAOs mocked or Testcontainers): precedence table — scraped over empty,
  scraped never over manual, manual over scraped, delete then re-scrape.
- `OsrmRoutingProviderTest` / `NominatimGeocoderTest` with `MockRestServiceServer` or an `HttpServer` stub:
  OK, NoRoute, 5xx, timeout, malformed JSON; geocoder sends the configured User-Agent and throttles.
- Controller test for auth: a user who cannot edit the option gets 403 on `PUT`/`DELETE`.
- Note: `SaltyVoteApplicationTests.contextLoads` needs a database. Testcontainers is already a test
  dependency; if adding DB-backed tests, add a `@ServiceConnection` Postgres container config rather than
  depending on `make dev`.

## 5. Frontend work

Dependencies: `leaflet` (runtime) and `@types/leaflet` (dev). Import Leaflet only inside `onMount`
(`const L = await import('leaflet')`) and import `leaflet/dist/leaflet.css` in the map component. Fix the
default marker icon paths (bundlers break them) by importing the PNGs or using `L.divIcon`.

Tiles: `https://tile.openstreetmap.org/{z}/{x}/{y}.png` with the required attribution
`© OpenStreetMap contributors`. Make the URL a `VITE_MAP_TILE_URL` env var with that default.

### 5.1 Files

```
frontend/src/lib/map/
  ListingMap.svelte        props: markers, origin, selectedId, editable, onPick(lat,lng)
  LocationEditor.svelte    search box (calls /geocode), result list, "pick on map", "clear"
  travel.ts                haversineKm, formatDuration, formatDistance, marker colour by duration
  travel.test.ts           only if a test runner is added (see 7); otherwise covered by svelte-check
frontend/src/routes/map/+page.svelte   global map
```

### 5.2 Behaviour

- **Vote page** (`routes/votes/[id]/+page.svelte` and the voter view `routes/vote/[id]/+page.svelte`):
  collapsible "Map" panel above the option list.
  - Origin marker (Vienna) + one marker per option with a location. Popup: label, city, picture thumbnail
    (existing `/options/{id}/picture` endpoint), straight-line km, driving km and h:mm, link to listing.
  - Dashed line origin → option on hover/selection; clicking a card in the list highlights the marker and
    vice versa.
  - Fit bounds to all markers + origin.
  - Options without location are listed under the map as "No location yet" with a "Set location" button
    for users with `canEdit`.
- **Option cards:** next to the existing `📍 country` and `⏱️ travelTime` add
  `🚗 742 km · 7 h 40 min from Vienna` (or `📏 380 km straight line` when no route, with a tooltip
  explaining why, e.g. "No road route – ferry or flight needed").
- **Option form** (`OptionForm.svelte`): new "Location" section using `LocationEditor`.
  - Shows the current location and its source ("from listing", "searched", "pinned").
  - Search city/address → pick a result → saved via `PUT`. "Pick on map" opens a small editable map; the
    click sets a `MANUAL_PIN`.
  - "Use estimate" buttons fill `travelTime` (route hours, 1 decimal) and `country` (country name from
    code via `Intl.DisplayNames`) when the user wants. Never automatic.
  - On create, the location is saved after the option is created (needs the option id); the form keeps the
    chosen location in local state until then.
- **Global map** `/map`: all options from `GET /api/v1/map/options`, filter by vote and "hide finished
  votes" (default on), marker colour by drive time (< 4 h, 4–8 h, 8–12 h, > 12 h / no route). Add a link
  from the home page header.
- **Sorting:** add "Sort by distance from Vienna" to the option list (uses `straightLineKm`, then route
  duration).

### 5.3 Accessibility / UX

- Map has an `aria-label`; every marker's information is also in the list, so the map is never the only
  way to get it.
- Loading and error states for geocoding ("No results", "Search temporarily unavailable").
- Mobile: map panel height 50vh, list below.

## 6. Delivery phases (one PR, separate commits; or one PR per phase)

1. **Data + manual location** – migration, jOOQ regen, `LocationService`, controller, geocoder, DTO
   enrichment, OpenAPI regen, `LocationEditor` in the form, distance chip with straight-line km.
   *Usable on its own.*
2. **Map on the vote pages** – Leaflet component, markers, popups, list ↔ map selection.
3. **Routing** – `RoutingProvider`, OSRM, event handler, scheduler, drive time in chip/popup/sort.
4. **Metadata extraction** – parser changes for Airbnb/Novasol, `upsertScraped`, tests.
5. **Global map** – endpoint + `/map` page.

## 7. Acceptance criteria

- [ ] An option whose listing page carries location metadata shows on the map after the scrape finishes,
      without user action.
- [ ] An option without extractable location shows "No location yet"; an editor can search "Medveja" and
      pick a result, or drop a pin; the marker appears and distance/time fill in within ~10 s.
- [ ] Re-scraping (link change or "refresh") never replaces a manual location.
- [ ] A Booking.com link can be added and located manually; no request is made to booking.com.
- [ ] A user without edit rights sees the map but gets no edit controls and 403 from the API.
- [ ] With OSRM unreachable, the UI shows straight-line distance and the scheduler fills the route later.
- [ ] Changing `travel.origin.*` and restarting recomputes all routes within a few scheduler runs.
- [ ] `./gradlew spotlessCheck test` and `cd frontend && npm run check && npm run build` pass.
- [ ] Generated jOOQ code and OpenAPI client are regenerated, not hand-edited.

## 8. Risks and open points

**Must handle**
- **Terms of service.** The existing Airbnb scraper already fetches listing pages; this plan adds no new
  fetches or targets. Do not add a Booking.com scraper. If Airbnb stops serving metadata, the manual path
  covers it.
- **Public OSM services are best-effort.** Nominatim and the OSRM demo server have usage policies (low
  volume, caching, identifying UA, no SLA). At this app's scale (tens of options) that is fine; the
  provider/base-URL config exists so the server can switch to OpenRouteService (free key, env var) or a
  self-hosted OSRM if they rate-limit.
- **Approximate coordinates.** Airbnb deliberately offsets pins. Fine for travel time; show "approximate
  location" in the popup.

**Minor / later**
- Driving time is car-only. Options with `flightNeeded = true` should show straight-line distance and the
  user's own `travelTime` first; route time second, if any.
- Per-vote origin (e.g. a trip starting from Graz) – schema already stores the origin per route; would need
  an `origin_*` column on `votes` and a form field.
- The frontend has no unit test runner. Adding Vitest just for `travel.ts` is optional; if added, wire it
  into `npm run check` or a separate `npm test` and mention it in the PR.
- Unrelated pre-existing issue (do not fix here): Selenium is a dependency but the runtime image has no
  browser (see `onboarding.md`).
