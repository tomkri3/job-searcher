-- Company list (RES, region/band filtered) as loaded from companies.jsonl.
create table company (
    ico                 text primary key,
    name                text        not null,
    legal_form_code     text,
    legal_form_label    text,
    natural_person      boolean     not null,
    katpo_code          text,
    min_employees       integer     not null,
    max_employees       integer,
    nace                text,
    district_code       text,
    municipality_code   text,
    municipality_name   text,
    address_text        text,
    postal_code         text,
    ruian_address_code  text,
    loaded_at           timestamptz not null default now()
);

-- Raw ARES JSON per ICO (not_found = the <ico>.404 marker; raw is then null).
create table ares_subject (
    ico         text primary key,
    raw         jsonb,
    not_found   boolean     not null default false,
    fetched_at  timestamptz not null,
    loaded_at   timestamptz not null default now()
);

-- A match run: a named validation run (v1, v2, ...) or the latest per-company cache of a data dir.
create table match_run (
    label            text primary key,
    kind             text        not null,
    matcher_version  integer,
    stats            jsonb,
    loaded_at        timestamptz not null default now()
);

create table website_match (
    run_label            text        not null references match_run (label) on delete cascade,
    ico                  text        not null,
    name                 text,
    website              text,
    status               text,
    method               text,
    source_name          text,
    evidence_type        text,
    evidence_url         text,
    http_fetches         integer,
    searches             integer,
    search_cache_hits    integer,
    fallback_tlds_tried  boolean,
    matcher_version      integer,
    elapsed_ms           bigint,
    search_skipped       boolean,
    error                text,
    raw                  jsonb       not null,
    loaded_at            timestamptz not null default now(),
    primary key (run_label, ico)
);
create index website_match_ico_idx on website_match (ico);

create table match_candidate (
    run_label      text    not null,
    ico            text    not null,
    ordinal        integer not null,
    domain         text,
    source         text,
    outcome        text,
    final_url      text,
    redirected_to  text,
    evidence_url   text,
    evidence_type  text,
    source_name    text,
    detail         text,
    primary key (run_label, ico, ordinal),
    foreign key (run_label, ico) references website_match (run_label, ico) on delete cascade
);
create index match_candidate_ico_idx on match_candidate (ico);
create index match_candidate_domain_idx on match_candidate (domain);

-- Raw search responses, exactly as cached on disk. cache_set = the data subdirectory
-- (match-cache, match-cache-eu, ...), because the same query hash can appear in several caches.
create table search_response (
    cache_set         text        not null,
    provider          text        not null,
    query_hash        text        not null,
    normalised_query  text,
    ico               text,
    hit_count         integer,
    raw               jsonb       not null,
    file_sha256       text        not null,
    fetched_at        timestamptz not null,
    loaded_at         timestamptz not null default now(),
    primary key (cache_set, provider, query_hash)
);
create index search_response_ico_idx on search_response (ico);

create table sample_company (
    ico            text primary key,
    res_name       text,
    ares_name      text,
    ares_active    boolean,
    legal_form     text,
    natural_person boolean,
    band           text,
    address        text,
    loaded_at      timestamptz not null default now()
);

create table ground_truth (
    ico           text primary key,
    name          text,
    address       text,
    true_website  text,
    truth_status  text not null,
    evidence_url  text,
    notes         text,
    source_file   text not null,
    loaded_at     timestamptz not null default now()
);

create table validation_report (
    label      text primary key,
    markdown   text        not null,
    file_mtime timestamptz not null,
    loaded_at  timestamptz not null default now()
);
