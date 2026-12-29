alter table vote_option_availability
    add column price_total  numeric(10, 2) null, -- EUR, whole stay including taxes; null if unknown
    add column price_guests integer        null, -- adults and children, null if the link does not say
    add column price_nights integer        null;
