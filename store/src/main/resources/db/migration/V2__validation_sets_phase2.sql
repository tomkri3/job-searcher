-- Several validation samples side by side: 'original' (the first sample) and further sets such as
-- 'fresh' (validation/<set>/sample.csv, truth-*.csv, report-*.md; their runs are match_run labels
-- '<set>/<run>').
alter table sample_company add column sample_set text not null default 'original';
alter table sample_company drop constraint sample_company_pkey;
alter table sample_company add primary key (sample_set, ico);

-- true_website may hold several sites separated by ' | ' (stored as written).
alter table ground_truth add column sample_set text not null default 'original';
alter table ground_truth drop constraint ground_truth_pkey;
alter table ground_truth add primary key (sample_set, ico);

-- source_file: the file number of a phase2 aggregator search ('01' for 01.json), so that a download
-- can recreate the file name; null for the match-cache sets.
alter table search_response add column source_file text;

-- Phase 2 job-source catalogue (phase2/job-sources.csv); every column is free text.
create table job_source (
    host                   text primary key,
    type                   text,
    found_via              text,
    region_page_url        text,
    region_ad_count        text,
    robots_allows_listing  text,
    terms_url              text,
    terms_verdict          text,
    terms_quote            text,
    machine_access         text,
    shows_employer_name    text,
    shows_ico              text,
    original_or_aggregator text,
    active                 text,
    notes                  text,
    loaded_at              timestamptz not null default now()
);
