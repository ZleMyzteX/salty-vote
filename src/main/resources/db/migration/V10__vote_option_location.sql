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
