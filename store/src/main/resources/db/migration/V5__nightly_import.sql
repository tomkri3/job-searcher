-- Nightly MPSV import: validators of the last download, what a run cost, and employers that a job
-- ad names but whose company data is not known yet.

-- etag: the ETag header of the file this run saw (null when the server sent none).
-- unchanged: the server answered 304 Not Modified; nothing was loaded or scored.
-- http_requests (V3) counts requests to the MPSV server only; ARES is counted separately.
-- ares_lookups: IČOs looked up at ARES over the network; ares_requests: the HTTP requests that took
-- (retries included); ares_errors: lookups that failed (not a 404).
-- triggered_by: 'schedule' or 'manual'.
alter table crawl_run add column etag text;
alter table crawl_run add column unchanged boolean not null default false;
alter table crawl_run add column ares_lookups integer;
alter table crawl_run add column ares_requests integer;
alter table crawl_run add column ares_errors integer;
alter table crawl_run add column triggered_by text;

-- A company row made from a job ad alone (name from the ad, everything else null or neutral:
-- natural_person false, min_employees 0) is a placeholder: it keeps the foreign keys of job and
-- job_ad satisfied and the merge key stable. A later run fills it from ARES, never changing the IČO.
-- No NOT NULL constraint of company had to change: name comes from the ad, and the neutral values
-- above satisfy natural_person and min_employees.
alter table company add column needs_enrichment boolean not null default false;
create index company_needs_enrichment_idx on company (ico) where needs_enrichment;
