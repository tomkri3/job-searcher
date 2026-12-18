-- Phase 2 job-ad data model: sources, crawl runs, deduplicated jobs, listings (ads), workplaces,
-- scores and careers pages.

-- Where a company row came from: the area list, or an employer named by a job ad (from RES).
alter table company
    add column origin text not null default 'area_list'
        check (origin in ('area_list', 'job_ad_employer'));

create table source (
    code                text primary key,
    name                text    not null,
    kind                text    not null check (kind in ('open_data', 'job_board', 'careers_page')),
    job_source_host     text references job_source (host),
    enabled             boolean not null default true
);
insert into source (code, name, kind) values
    ('mpsv', 'MPSV open data: free job vacancies', 'open_data'),
    ('careers_page', 'Employer careers pages', 'careers_page');

create table crawl_run (
    id                    bigserial primary key,
    source_code           text        not null references source (code),
    started_at            timestamptz not null default now(),
    finished_at           timestamptz,
    status                text        not null default 'running'
                              check (status in ('running', 'ok', 'failed')),
    source_last_modified  timestamptz,
    ads_seen              integer,
    ads_new               integer,
    ads_changed           integer,
    ads_closed            integer,
    http_requests         integer,
    error                 text
);
create index crawl_run_source_idx on crawl_run (source_code, started_at);

-- A deduplicated position: the same employer, title and municipality seen in one or more ads.
create table job (
    id                 bigserial primary key,
    employer_ico       char(8) references company (ico),
    title_norm         text        not null,
    municipality_code  char(6),
    merge_key          text        not null unique,
    first_seen_at      timestamptz not null default now(),
    last_seen_at       timestamptz not null default now(),
    closed_at          timestamptz,
    status             text        not null default 'open' check (status in ('open', 'closed'))
);
create index job_employer_idx on job (employer_ico);
create index job_municipality_idx on job (municipality_code);

-- One listing at one source.
create table job_ad (
    id                bigserial primary key,
    source_code       text        not null references source (code),
    source_ad_id      text        not null,
    job_id            bigint      not null references job (id),
    url               text,
    title             text        not null,
    employer_ico      char(8) references company (ico) check (employer_ico ~ '^[0-9]{8}$'),
    employer_name     text,
    cz_isco           text check (cz_isco ~ '^[0-9]{1,5}$'),
    places_count      integer check (places_count > 0),
    -- numeric, not integer: the data has fractional hourly rates (e.g. 148.3)
    wage_from         numeric(10, 2),
    wage_to           numeric(10, 2),
    wage_unit         text check (wage_unit in ('month', 'hour')),
    hours_per_week    numeric,
    shift             text,
    education_min     text,
    employment_types  text[],
    languages         jsonb,
    description       text,
    posted_at         date,
    changed_at        timestamptz,
    valid_until       date,
    start_date        date,
    location_kind     text check (location_kind in
                          ('address', 'municipality', 'district', 'country', 'free_text', 'unknown')),
    first_seen_at     timestamptz not null default now(),
    last_seen_at      timestamptz not null default now(),
    closed_at         timestamptz,
    first_seen_run    bigint      not null references crawl_run (id),
    last_seen_run     bigint      not null references crawl_run (id),
    content_hash      text        not null,
    raw               jsonb       not null,
    constraint job_ad_source_ad_uq unique (source_code, source_ad_id),
    constraint job_ad_wage_range check (wage_to is null or wage_to >= wage_from)
);
create index job_ad_job_idx on job_ad (job_id);
create index job_ad_employer_idx on job_ad (employer_ico);
create index job_ad_last_run_idx on job_ad (last_seen_run);

-- The workplaces of an ad (1..n; none for country-wide or unlocated ads).
create table job_ad_location (
    ad_id               bigint  not null references job_ad (id) on delete cascade,
    ord                 integer not null,
    municipality_code   char(6),
    district_code       text,
    region_code         text,
    ruian_address_code  text,
    address_text        text,
    postal_code         text,
    in_area             boolean not null,
    primary key (ad_id, ord)
);
create index job_ad_location_muni_idx on job_ad_location (municipality_code);

create table job_score (
    job_id            bigint primary key references job (id),
    scorer_version    integer     not null,
    rule_score        integer     not null default 0,
    llm_verdict       text,
    mentions_language boolean     not null default false,
    office_role       boolean     not null default false,
    junior            boolean     not null default false,
    tier              integer     not null check (tier in (1, 2, 3, 9)),
    scored_at         timestamptz not null default now()
);

create table careers_page (
    id               bigserial primary key,
    company_ico      char(8)     not null references company (ico),
    url              text        not null unique,
    kind             text        not null check (kind in ('html', 'teamio', 'recruitis', 'other')),
    found_at         timestamptz not null default now(),
    last_checked_at  timestamptz,
    etag             text,
    last_modified    text,
    content_hash     text,
    last_status      integer
);
create index careers_page_company_idx on careers_page (company_ico);
