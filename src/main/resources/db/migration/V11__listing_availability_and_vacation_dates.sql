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
