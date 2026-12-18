-- Job boards as sources of job ads. Their ads are read by the board readers (module boards), with
-- the same job/job_ad model as the MPSV open data.
insert into source (code, name, kind) values
    ('jenprace', 'jenprace.cz', 'job_board'),
    ('easyprace', 'easy-prace.cz', 'job_board'),
    ('dobraprace', 'dobraprace.cz', 'job_board');

-- complete: the run saw every live in-area ad of its source (a complete sweep). An ad of a board
-- is closed only when it is missing from two complete sweeps in a row. Null for runs of the MPSV
-- source, which closes by its single file.
alter table crawl_run add column complete boolean;
