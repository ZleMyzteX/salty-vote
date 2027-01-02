-- Pictures uploaded by users. Unlike the fetched ones they cannot be downloaded again, and the files of the container
-- do not survive a redeploy, so they are kept here
create table vote_option_picture
(
    vote_option_id bigint primary key references vote_options (id) on delete cascade,
    content        bytea       not null,
    content_type   text        not null,
    updated_at     timestamptz not null default now()
);
