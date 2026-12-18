-- Map: WGS84 points of RUIAN address points and of municipalities, filled by the geocoder from the
-- public CUZK RUIAN service. A failed lookup is kept with null lat/lon and retried after 30 days.
create table geo_point (
    kind        text             not null check (kind in ('address', 'municipality')),
    code        text             not null,
    lat         double precision,
    lon         double precision,
    fetched_at  timestamptz      not null default now(),
    primary key (kind, code),
    check ((lat is null) = (lon is null))
);
