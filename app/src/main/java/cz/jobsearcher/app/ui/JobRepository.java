package cz.jobsearcher.app.ui;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** All SQL of the UI. */
@Repository
class JobRepository {
  private final JdbcClient jdbc;

  JobRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  private static final RowMapper<JobRow> JOB_ROW =
      (rs, n) ->
          new JobRow(
              rs.getLong("job_id"),
              trim(rs.getString("employer_ico")),
              rs.getString("employer_name"),
              rs.getTimestamp("first_seen_at").toInstant(),
              rs.getInt("tier"),
              rs.getBoolean("technical"),
              rs.getBoolean("manual"),
              rs.getBoolean("language_job"),
              rs.getString("source_ad_id"),
              rs.getString("title"),
              rs.getString("cz_isco"),
              (Integer) rs.getObject("places_count"),
              rs.getBigDecimal("wage_from"),
              rs.getBigDecimal("wage_to"),
              rs.getString("wage_unit"),
              date(rs, "posted_at"),
              rs.getString("education_min"),
              strings(rs.getArray("employment_types")),
              rs.getBoolean("newest_mentions_language"),
              date(rs, "language_posted_at"),
              rs.getInt("open_ads"),
              trim(rs.getString("town_code")),
              rs.getString("town_name"),
              rs.getString("review_state"),
              rs.getString("review_note"));

  /** Every open in-area job (hidden ones included; the caller filters). */
  List<JobRow> allJobs() {
    return jdbc.sql("select * from job_list").query(JOB_ROW).list();
  }

  /**
   * The map point (lat, lon) of every job that has one: the address point of the job's in-area
   * workplace (newest listing first, a workplace with a RUIAN address before one without), else the
   * point of its municipality. Jobs without a stored point are missing.
   */
  Map<Long, double[]> jobPoints() {
    var out = new java.util.HashMap<Long, double[]>();
    jdbc.sql(
            "select v.job_id, coalesce(ga.lat, gm.lat) as lat, coalesce(ga.lon, gm.lon) as lon"
                + " from job_list v join lateral ("
                + "   select l.ruian_address_code, trim(l.municipality_code) as muni"
                + "   from job_ad a join job_ad_location l on l.ad_id = a.id"
                + "   where a.job_id = v.job_id and a.closed_at is null and l.in_area"
                + "   order by (a.id = v.ad_id) desc, (l.ruian_address_code is not null) desc, l.ord"
                + "   limit 1) loc on true"
                + " left join geo_point ga on ga.kind = 'address' and ga.code = loc.ruian_address_code"
                + " left join geo_point gm on gm.kind = 'municipality' and gm.code = loc.muni"
                + " where coalesce(ga.lat, gm.lat) is not null")
        .query((rs, n) -> {
          out.put(rs.getLong(1), new double[] {rs.getDouble(2), rs.getDouble(3)});
          return null;
        })
        .list();
    return out;
  }

  Optional<JobRow> job(long id) {
    return jdbc.sql("select * from job_list where job_id = ?").param(id).query(JOB_ROW).optional();
  }

  /** In-area towns, for the town filter: code to name. */
  List<Map.Entry<String, String>> towns() {
    return jdbc.sql("select code, name from municipality where in_area order by name")
        .query((rs, n) -> Map.entry(rs.getString(1).trim(), rs.getString(2)))
        .list();
  }

  Optional<Instant> lastUpdate() {
    return jdbc.sql(
            "select max(finished_at) from crawl_run where status = 'ok' and finished_at is not null")
        .query((rs, n) -> rs.getTimestamp(1) == null ? null : rs.getTimestamp(1).toInstant())
        .optional();
  }

  // ------------------------------------------------------------- detail

  record Listing(
      long id,
      String sourceAdId,
      LocalDate postedAt,
      String education,
      LocalDate startDate,
      java.math.BigDecimal wageFrom,
      java.math.BigDecimal wageTo,
      String wageUnit,
      List<String> employment,
      String shift,
      java.math.BigDecimal hoursPerWeek,
      Integer places,
      boolean mentionsLanguage,
      String description,
      String sourceCode,
      String sourceName,
      String url) {}

  /** Open listings of a job, newest first. */
  List<Listing> openListings(long jobId) {
    return jdbc.sql(
            "select a.id, a.source_ad_id, a.posted_at, a.education_min, a.start_date, a.wage_from,"
                + " a.wage_to, a.wage_unit, a.employment_types, a.shift, a.hours_per_week,"
                + " a.places_count, coalesce(a.mentions_language, false) as ml, a.description,"
                + " a.source_code, s.name as source_name, a.url from job_ad a"
                + " join source s on s.code = a.source_code"
                + " where a.job_id = ? and a.closed_at is null"
                + " order by a.posted_at desc nulls last, a.id desc")
        .param(jobId)
        .query((rs, n) ->
            new Listing(
                rs.getLong("id"),
                rs.getString("source_ad_id"),
                date(rs, "posted_at"),
                rs.getString("education_min"),
                date(rs, "start_date"),
                rs.getBigDecimal("wage_from"),
                rs.getBigDecimal("wage_to"),
                rs.getString("wage_unit"),
                strings(rs.getArray("employment_types")),
                rs.getString("shift"),
                rs.getBigDecimal("hours_per_week"),
                (Integer) rs.getObject("places_count"),
                rs.getBoolean("ml"),
                rs.getString("description"),
                rs.getString("source_code"),
                rs.getString("source_name"),
                rs.getString("url")))
        .list();
  }

  /** The earliest listing date of the job, closed listings included. */
  Optional<LocalDate> firstListed(long jobId) {
    return jdbc.sql(
            "select min(coalesce(posted_at, first_seen_at::date)) from job_ad where job_id = ?")
        .param(jobId)
        .query((rs, n) -> date(rs, 1))
        .optional();
  }

  record Workplace(String address, String postalCode, String town) {}

  /** The workplace of a listing: the first in-area one, else the first. */
  Optional<Workplace> workplace(long adId) {
    return jdbc.sql(
            "select l.address_text, l.postal_code, m.name from job_ad_location l"
                + " left join municipality m on m.code = l.municipality_code"
                + " where l.ad_id = ? order by l.in_area desc, l.ord limit 1")
        .param(adId)
        .query((rs, n) -> new Workplace(rs.getString(1), rs.getString(2), rs.getString(3)))
        .optional();
  }

  record Company(String name, String seat) {}

  Optional<Company> company(String ico) {
    if (ico == null) {
      return Optional.empty();
    }
    return jdbc.sql("select name, municipality_name from company where ico = ?")
        .param(ico)
        .query((rs, n) -> new Company(rs.getString(1), rs.getString(2)))
        .optional();
  }

  // ------------------------------------------------------------- review

  boolean jobExists(long jobId) {
    return jdbc.sql("select count(*) from job where id = ?").param(jobId).query(Long.class).single()
        > 0;
  }

  Optional<String> state(long jobId) {
    return jdbc.sql("select state from job_review where job_id = ? and state is not null")
        .param(jobId)
        .query(String.class)
        .optional();
  }

  void setState(long jobId, String state) {
    jdbc.sql(
            "insert into job_review (job_id, state) values (?, ?) on conflict (job_id)"
                + " do update set state = excluded.state, updated_at = now()")
        .param(jobId)
        .param(state)
        .update();
  }

  void setNote(long jobId, String note) {
    jdbc.sql(
            "insert into job_review (job_id, note) values (?, ?) on conflict (job_id)"
                + " do update set note = excluded.note, updated_at = now()")
        .param(jobId)
        .param(note)
        .update();
  }

  // ------------------------------------------------------------- admin

  record CrawlRun(
      long id,
      String source,
      Instant started,
      Instant finished,
      String status,
      Integer seen,
      Integer added,
      Integer changed,
      Integer closed,
      String error,
      boolean unchanged,
      Integer httpRequests,
      Integer aresLookups,
      Integer aresErrors,
      String triggeredBy) {}

  List<CrawlRun> lastRuns(int limit) {
    return jdbc.sql(
            "select id, source_code, started_at, finished_at, status, ads_seen, ads_new,"
                + " ads_changed, ads_closed, error, unchanged, http_requests, ares_lookups,"
                + " ares_errors, triggered_by from crawl_run"
                + " order by started_at desc, id desc limit ?")
        .param(limit)
        .query((rs, n) ->
            new CrawlRun(
                rs.getLong(1),
                rs.getString(2),
                rs.getTimestamp(3).toInstant(),
                rs.getTimestamp(4) == null ? null : rs.getTimestamp(4).toInstant(),
                rs.getString(5),
                (Integer) rs.getObject(6),
                (Integer) rs.getObject(7),
                (Integer) rs.getObject(8),
                (Integer) rs.getObject(9),
                rs.getString(10),
                rs.getBoolean(11),
                (Integer) rs.getObject(12),
                (Integer) rs.getObject(13),
                (Integer) rs.getObject(14),
                rs.getString(15)))
        .list();
  }

  /** Open in-area jobs by tier. */
  Map<Integer, Long> jobsByTier() {
    var out = new java.util.TreeMap<Integer, Long>();
    jdbc.sql("select tier, count(*) from job_list group by tier")
        .query((rs, n) -> {
          out.put(rs.getInt(1), rs.getLong(2));
          return null;
        })
        .list();
    return out;
  }

  // ------------------------------------------------------------- helpers

  private static String trim(String s) {
    return s == null ? null : s.strip();
  }

  private static LocalDate date(ResultSet rs, String column) throws SQLException {
    var d = rs.getDate(column);
    return d == null ? null : d.toLocalDate();
  }

  private static LocalDate date(ResultSet rs, int column) throws SQLException {
    var d = rs.getDate(column);
    return d == null ? null : d.toLocalDate();
  }

  private static List<String> strings(Array array) throws SQLException {
    if (array == null) {
      return List.of();
    }
    return Arrays.stream((Object[]) array.getArray()).map(Object::toString).toList();
  }
}
