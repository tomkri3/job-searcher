package cz.jobsearcher.app.ui;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.springframework.jdbc.core.JdbcTemplate;

/** Inserts fictional jobs straight into the V3/V4 tables. */
final class Seed {
  private final JdbcTemplate jdbc;
  private long run;
  private int counter;

  Seed(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /** A listing and the job around it, with sensible defaults. */
  static final class Ad {
    String ico = "00000001";
    String employer = "Zorbex s.r.o.";
    String title = "Referent";
    String town = "999999";
    int tier = 3;
    boolean languageJob;
    boolean technical;
    boolean manual;
    boolean mentionsLanguage;
    Instant firstSeen = Instant.parse("2026-12-01T08:00:00Z");
    LocalDate posted = LocalDate.parse("2026-12-10");
    BigDecimal wageFrom = new BigDecimal("40000");
    BigDecimal wageTo;
    String unit = "month";
    String education = "stredOdbor";
    String contract = "plny";
    String shift = "jednoSm";
    Integer places = 1;
    String description = "Popis práce.";
    LocalDate start = LocalDate.parse("2027-01-01");
    String sourceId;
    String status = "open";
    boolean closedAd;
    String address = "Testovací 1";
    String isco = "33111";

    Ad ico(String v) {
      ico = v;
      return this;
    }

    Ad employer(String v) {
      employer = v;
      return this;
    }

    Ad title(String v) {
      title = v;
      return this;
    }

    Ad town(String v) {
      town = v;
      return this;
    }

    Ad tier(int v) {
      tier = v;
      return this;
    }

    Ad language(boolean job, boolean ad) {
      languageJob = job;
      mentionsLanguage = ad;
      return this;
    }

    Ad manual(boolean v) {
      manual = v;
      return this;
    }

    Ad technical(boolean v) {
      technical = v;
      return this;
    }

    Ad firstSeen(String v) {
      firstSeen = Instant.parse(v);
      return this;
    }

    Ad posted(String v) {
      posted = LocalDate.parse(v);
      return this;
    }

    Ad wage(String from, String to, String u) {
      wageFrom = from == null ? null : new BigDecimal(from);
      wageTo = to == null ? null : new BigDecimal(to);
      unit = u;
      return this;
    }

    Ad education(String v) {
      education = v;
      return this;
    }

    Ad places(Integer v) {
      places = v;
      return this;
    }

    Ad description(String v) {
      description = v;
      return this;
    }

    Ad start(String v) {
      start = v == null ? null : LocalDate.parse(v);
      return this;
    }

    Ad sourceId(String v) {
      sourceId = v;
      return this;
    }

    Ad isco(String v) {
      isco = v;
      return this;
    }

    Ad address(String v) {
      address = v;
      return this;
    }
  }

  static Ad ad() {
    return new Ad();
  }

  void reset() {
    jdbc.execute(
        "truncate job_review, job_ad_location, job_ad, job_score, job, crawl_run, municipality,"
            + " company restart identity cascade");
    run = 0;
    counter = 0;
  }

  void town(String code, String name) {
    jdbc.update("insert into municipality (code, name, in_area) values (?,?,true)", code, name);
  }

  void company(String ico, String name, String seat) {
    jdbc.update(
        "insert into company (ico, name, natural_person, min_employees, municipality_name)"
            + " values (?,?,false,10,?) on conflict (ico) do nothing",
        ico,
        name,
        seat);
  }

  long crawlRun(String status, String finished) {
    return jdbc.queryForObject(
        "insert into crawl_run (source_code, started_at, finished_at, status, ads_seen, ads_new,"
            + " ads_changed, ads_closed) values ('mpsv', ?::timestamptz, ?::timestamptz, ?,"
            + " 10, 2, 1, 0) returning id",
        Long.class,
        finished == null ? "2026-12-17T20:00:00Z" : finished,
        finished,
        status);
  }

  private long run() {
    if (run == 0) {
      run = crawlRun("ok", "2026-12-17T20:05:00Z");
    }
    return run;
  }

  /** Inserts a job with its first listing; returns the job id. */
  long job(Ad a) {
    company(a.ico, a.employer, "Praha");
    long job =
        jdbc.queryForObject(
            "insert into job (employer_ico, title_norm, municipality_code, merge_key,"
                + " first_seen_at, status) values (?,?,?,?,?,?) returning id",
            Long.class,
            a.ico,
            a.title.toLowerCase(),
            a.town,
            "k" + (counter++),
            java.sql.Timestamp.from(a.firstSeen),
            a.status);
    jdbc.update(
        "insert into job_score (job_id, scorer_version, tier, technical, manual, mentions_language)"
            + " values (?,2,?,?,?,?)",
        job,
        a.tier,
        a.technical,
        a.manual,
        a.languageJob);
    ad(job, a);
    return job;
  }

  /** Adds a listing to an existing job. */
  long ad(long job, Ad a) {
    String source = a.sourceId != null ? a.sourceId : String.valueOf(1000 + counter++);
    long id =
        jdbc.queryForObject(
            "insert into job_ad (source_code, source_ad_id, job_id, title, employer_ico,"
                + " employer_name, places_count, wage_from, wage_to, wage_unit, shift,"
                + " education_min, employment_types, description, posted_at, start_date,"
                + " first_seen_run, last_seen_run, content_hash, raw, mentions_language,"
                + " closed_at, first_seen_at)"
                + " values ('mpsv',?,?,?,?,?,?,?,?,?,?,?,array[?],?,?,?,?,?,'h','{}'::jsonb,?,"
                + " case when ? then now() end, ?) returning id",
            Long.class,
            source,
            job,
            a.title,
            a.ico,
            a.employer,
            a.places,
            a.wageFrom,
            a.wageTo,
            a.unit,
            a.shift,
            a.education,
            a.contract,
            a.description,
            a.posted == null ? null : java.sql.Date.valueOf(a.posted),
            a.start == null ? null : java.sql.Date.valueOf(a.start),
            run(),
            run(),
            a.mentionsLanguage,
            a.closedAd,
            java.sql.Timestamp.from(a.firstSeen));
    jdbc.update("update job_ad set cz_isco = ? where id = ?", a.isco, id);
    jdbc.update(
        "insert into job_ad_location (ad_id, ord, municipality_code, address_text, postal_code,"
            + " in_area) values (?,0,?,?,'73581',true)",
        id,
        a.town,
        a.address);
    return id;
  }

  void review(long job, String state) {
    jdbc.update(
        "insert into job_review (job_id, state) values (?,?) on conflict (job_id) do update set"
            + " state = excluded.state",
        job,
        state);
  }
}
