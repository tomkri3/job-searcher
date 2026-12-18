-- Phase 2 UI: per-job review state, area municipality names, scorer flags, the job list view.

-- The job seeker's own state per job: saved, applied or hidden (null = only a note).
create table job_review (
    job_id      bigint primary key references job (id),
    state       text check (state in ('saved', 'applied', 'hidden')),
    note        text,
    updated_at  timestamptz not null default now()
);

-- Display names of municipalities; filled by the loader for the area.
create table municipality (
    code     char(6) primary key,
    name     text    not null,
    in_area  boolean not null
);

-- technical: the CZ-ISCO code has a technical prefix (rule scorer, version 2).
alter table job_score add column technical boolean not null default false;
-- manual: the CZ-ISCO code has a manual-work prefix.
alter table job_score add column manual boolean not null default false;

-- Per listing: does its text name the preferred language. Null = not computed yet (the loader
-- fills it on the next load).
alter table job_ad add column mentions_language boolean;

-- One row per open job with at least one in-area workplace on an open listing: the data of the
-- offers page. "Newest" listing = latest posted_at among the open listings (ties: highest id).
create view job_list as
select j.id                              as job_id,
       j.employer_ico,
       coalesce(n.employer_name, c.name) as employer_name,
       j.first_seen_at,
       s.tier,
       s.office_role,
       s.technical,
       s.manual,
       s.mentions_language                as language_job,
       n.id                              as ad_id,
       n.source_ad_id,
       n.title,
       n.cz_isco,
       n.places_count,
       n.wage_from,
       n.wage_to,
       n.wage_unit,
       n.posted_at,
       n.education_min,
       n.employment_types,
       coalesce(n.mentions_language, false) as newest_mentions_language,
       (select max(x.posted_at) from job_ad x
         where x.job_id = j.id and x.closed_at is null and x.mentions_language) as language_posted_at,
       (select count(*) from job_ad x
         where x.job_id = j.id and x.closed_at is null) as open_ads,
       loc.municipality_code             as town_code,
       m.name                            as town_name,
       r.state                           as review_state,
       r.note                            as review_note
from job j
join job_score s on s.job_id = j.id
join lateral (
    select a.* from job_ad a
    where a.job_id = j.id and a.closed_at is null
    order by a.posted_at desc nulls last, a.id desc
    limit 1
) n on true
join lateral (
    select l.municipality_code
    from job_ad a join job_ad_location l on l.ad_id = a.id
    where a.job_id = j.id and a.closed_at is null and l.in_area
    order by (a.id = n.id) desc, l.ord
    limit 1
) loc on true
left join municipality m on m.code = loc.municipality_code
left join company c on c.ico = j.employer_ico
left join job_review r on r.job_id = j.id
where j.status = 'open';
