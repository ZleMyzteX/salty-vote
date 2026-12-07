alter table votes add column community boolean not null default false;

alter table vote_options add column created_by uuid references users (uuid);
update vote_options o set created_by = v.creator_id from votes v where o.vote_id = v.id;
alter table vote_options alter column created_by set not null;
