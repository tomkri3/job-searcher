package cz.jobsearcher.jobs;

import cz.jobsearcher.boards.BoardAd;
import cz.jobsearcher.boards.BoardReadResult;
import cz.jobsearcher.companies.Company;
import cz.jobsearcher.companies.CompanyListFile;
import cz.jobsearcher.jobs.boards.Localities;
import cz.jobsearcher.store.DataExporter;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.postgresql.util.PSQLException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Loads the MPSV file into the job model with batched, idempotent JDBC upserts. An ad whose {@code
 * content_hash} is unchanged only gets its last-seen tracking updated; a second load of the same
 * file therefore counts 0 new and 0 changed. Rows the database rejects are not coerced: the chunk
 * is retried row by row and each rejection is counted under the violated constraint.
 */
public final class JobModelLoader {
  private static final Logger LOG = LoggerFactory.getLogger(JobModelLoader.class);
  private static final String MPSV = "mpsv";
  private static final int CHUNK = 1000;
  private static final int SCORER_VERSION = RuleScorer.VERSION;
  private static final Pattern ICO = Pattern.compile("[0-9]{8}");

  private final DataSource ds;
  private final JobAdMapper mapper;
  private final Area area;
  private final JobScorer scorer;
  private final LanguageMatch language;
  private Scope scope = Scope.ALL;
  private EmployerResolver resolver;
  private boolean scoreAfterLoad = true;

  /** Which ads of the file are stored. */
  public enum Scope {
    /** Every ad (model validation on a PC). */
    ALL,
    /** Only ads with at least one workplace in the area; stored ads that fell out are closed. */
    AREA
  }

  public JobModelLoader(DataSource ds, Area area, LanguageMatch language) {
    this(ds, area, language, ScoringConfig.empty());
  }

  public JobModelLoader(DataSource ds, Area area, LanguageMatch language, ScoringConfig scoring) {
    this.ds = ds;
    this.area = area;
    this.language = language;
    this.mapper = new JobAdMapper(area, language);
    this.scorer = new JobScorer(scoring, language);
  }

  /** The scope of the next loads (default {@link Scope#ALL}). */
  public JobModelLoader scope(Scope scope) {
    this.scope = scope;
    return this;
  }

  /**
   * Whether {@link #loadInto} runs the scorer at its end (default true). The nightly import sets it
   * to false and calls {@link #scoreOpenJobs()} once after all sources.
   */
  public JobModelLoader scoreAfterLoad(boolean score) {
    this.scoreAfterLoad = score;
    return this;
  }

  /** Scores every open job (see {@link JobScorer}) and commits. */
  public void scoreOpenJobs() throws SQLException {
    try (Connection c = ds.getConnection()) {
      c.setAutoCommit(false);
      scorer.scoreOpenJobs(c);
      c.commit();
    }
  }

  /** How unknown employers are resolved; default none (the ad is rejected by the foreign key). */
  public JobModelLoader employerResolver(EmployerResolver resolver) {
    this.resolver = resolver;
    return this;
  }

  /** Upserts the area's municipality names (code as the name when none is configured). */
  void syncMunicipalities(Connection c) throws SQLException {
    try (PreparedStatement ps =
        c.prepareStatement(
            "insert into municipality (code, name, in_area) values (?,?,true)"
                + " on conflict (code) do update set name = excluded.name, in_area = true")) {
      for (String code : area.municipalityCodes()) {
        String name = area.municipalityNames().get(code);
        if (name == null) {
          LOG.warn(
              "no display name for area municipality {}; set area.municipalityCodeNames", code);
          name = code;
        }
        ps.setString(1, code);
        ps.setString(2, name);
        ps.addBatch();
      }
      ps.executeBatch();
    }
    try (PreparedStatement ps =
        c.prepareStatement("update municipality set in_area = false where code <> all(?)")) {
      ps.setArray(1, c.createArrayOf("text", area.municipalityCodes().toArray()));
      ps.executeUpdate();
    }
    c.commit();
  }

  /** Applies the Flyway migrations. */
  public static void migrate(DataSource ds) {
    DataExporter.migrate(ds);
  }

  /** Loads the area list (companies.jsonl) as {@code origin='area_list'}. Returns the row count. */
  public int loadAreaList(Path companiesJsonl) throws SQLException {
    List<Company> list = CompanyListFile.read(companiesJsonl);
    try (Connection c = ds.getConnection()) {
      c.setAutoCommit(false);
      insertCompanies(c, list, "area_list", true);
      c.commit();
    }
    return list.size();
  }

  /**
   * Loads one MPSV file as one crawl run, taking unknown employers from a local RES CSV (the
   * resolver set by {@link #employerResolver} is not used).
   *
   * @param resCsv the ČSÚ register; employers named by ads and missing from {@code company} are
   *     taken from it as {@code job_ad_employer}. May be null or missing.
   */
  public LoadStats load(Path mpsvFile, Instant sourceLastModified, Path resCsv)
      throws SQLException {
    var saved = resolver;
    resolver = new ResEmployerResolver(ds, resCsv);
    try {
      return loadInto(mpsvFile, sourceLastModified, null);
    } finally {
      resolver = saved;
    }
  }

  /**
   * Loads one MPSV file with the configured scope and employer resolver.
   *
   * @param existingRun a {@code crawl_run} the caller opened; the loader fills in its counters and
   *     status instead of opening one. Null: the loader opens its own.
   */
  public LoadStats loadInto(Path mpsvFile, Instant sourceLastModified, Long existingRun)
      throws SQLException {
    long t0 = System.nanoTime();
    var stats = new LoadStats();
    if (existingRun != null) {
      stats.runId = existingRun;
      runId = existingRun;
    }
    boolean ownRun = existingRun == null;

    // pass 1: the employers the ads to be stored name, then resolve the unknown ones
    if (resolver != null) {
      try {
        resolver.resolve(unknownEmployers(mpsvFile), stats);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException("interrupted while resolving employers", e);
      }
    }
    try (Connection c = ds.getConnection()) {
      c.setAutoCommit(false);
      syncMunicipalities(c);
      if (ownRun) {
        stats.runId = startRun(c, sourceLastModified);
      }
      boolean ok = false;
      try {
        var chunk = new ArrayList<JobAdRow>(CHUNK);
        MpsvParser.parse(
            mpsvFile,
            node -> {
              stats.adsSeen++;
              JobAdRow row;
              try {
                row = mapper.map(node);
              } catch (MappingException e) {
                stats.reject("mapping: " + e.field(), e.portalId());
                return;
              }
              if (!inScope(row)) {
                stats.adsOutOfScope++;
                return;
              }
              chunk.add(row);
              if (chunk.size() >= CHUNK) {
                try {
                  flush(c, chunk, stats, MPSV);
                } catch (SQLException e) {
                  throw new IllegalStateException(e);
                }
                chunk.clear();
              }
            });
        flush(c, chunk, stats, MPSV);
        if (stats.adsSeen == 0) {
          // an empty or wrong file must not close every ad
          throw new IllegalStateException("the file holds no ads (polozky is empty or missing)");
        }
        closeMissing(c, stats);
        if (scoreAfterLoad) {
          scorer.scoreOpenJobs(c);
        }
        c.commit();
        finishRun(c, stats, "ok", null);
        ok = true;
      } finally {
        if (!ok) {
          c.rollback();
          finishRun(c, stats, "failed", "load aborted; see log");
        }
      }
    }
    stats.loadMillis = (System.nanoTime() - t0) / 1_000_000;
    return stats;
  }

  // ---------------------------------------------------------------- boards

  /**
   * Loads the result of one board run into the crawl run {@code runId} (opened by the caller, who
   * also finishes it and runs the scorer). Ads are inserted or updated, every seen id gets its
   * last-seen tracking, gone ids are closed at once. When the sweep is complete, open ads of the
   * source missing from this run and from the previous complete run are closed (an ad survives one
   * missed sweep). An empty seen set never counts as a complete sweep. Finally jobs are opened and
   * closed as after an MPSV load.
   */
  public LoadStats loadBoard(String sourceCode, BoardReadResult result, long runId)
      throws SQLException {
    var stats = new LoadStats();
    stats.runId = runId;
    this.runId = runId;
    var boardMapper = new BoardAdMapper(new Localities(area), language, EmployerNames.load(ds));
    List<JobAdRow> rows = new ArrayList<>();
    for (BoardAd ad : result.ads()) {
      try {
        rows.add(boardMapper.map(ad));
      } catch (MappingException e) {
        stats.reject("mapping: " + e.field(), ad.sourceAdId());
      }
    }
    stats.adsSeen = Math.max(result.seenIds().size(), rows.size());
    if (resolver != null) {
      try {
        resolver.resolve(unknownBoardEmployers(rows), stats);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException("interrupted while resolving employers", e);
      }
    }
    try (Connection c = ds.getConnection()) {
      c.setAutoCommit(false);
      for (int i = 0; i < rows.size(); i += CHUNK) {
        flush(
            c,
            new ArrayList<>(rows.subList(i, Math.min(rows.size(), i + CHUNK))),
            stats,
            sourceCode);
      }
      try (PreparedStatement ps =
          c.prepareStatement(
              "update job_ad set last_seen_at = now(), last_seen_run = ?, closed_at = null"
                  + " where source_code = ? and source_ad_id = any(?)")) {
        ps.setLong(1, runId);
        ps.setString(2, sourceCode);
        ps.setArray(3, c.createArrayOf("text", result.seenIds().toArray()));
        ps.executeUpdate();
      }
      try (PreparedStatement ps =
          c.prepareStatement(
              "update job_ad set closed_at = now() where source_code = ? and closed_at is null"
                  + " and source_ad_id = any(?)")) {
        ps.setString(1, sourceCode);
        ps.setArray(2, c.createArrayOf("text", result.goneIds().toArray()));
        stats.adsClosed += ps.executeUpdate();
      }
      if (result.completeSweep() && !result.seenIds().isEmpty()) {
        Long previous = null;
        try (PreparedStatement ps =
            c.prepareStatement(
                "select max(id) from crawl_run where source_code = ? and complete"
                    + " and status = 'ok' and id < ?")) {
          ps.setString(1, sourceCode);
          ps.setLong(2, runId);
          try (ResultSet rs = ps.executeQuery()) {
            if (rs.next() && rs.getObject(1) != null) {
              previous = rs.getLong(1);
            }
          }
        }
        if (previous != null) {
          try (PreparedStatement ps =
              c.prepareStatement(
                  "update job_ad set closed_at = now() where source_code = ? and closed_at is null"
                      + " and last_seen_run < ?")) {
            ps.setString(1, sourceCode);
            ps.setLong(2, previous);
            stats.adsClosed += ps.executeUpdate();
          }
        }
      }
      updateJobStatus(c);
      c.commit();
    }
    return stats;
  }

  /** IČO to name of the ads' employers that have no company row. */
  private Map<String, String> unknownBoardEmployers(List<JobAdRow> rows) throws SQLException {
    Map<String, String> named = new TreeMap<>();
    for (JobAdRow r : rows) {
      if (r.employerIco() != null) {
        named.putIfAbsent(r.employerIco(), r.employerName());
      }
    }
    try (Connection c = ds.getConnection();
        PreparedStatement ps = c.prepareStatement("select ico from company where ico = any(?)")) {
      ps.setArray(1, c.createArrayOf("text", named.keySet().toArray()));
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          named.remove(rs.getString(1).strip());
        }
      }
    }
    return named;
  }

  // ---------------------------------------------------------------- chunk

  private void flush(Connection c, List<JobAdRow> chunk, LoadStats stats, String source)
      throws SQLException {
    if (chunk.isEmpty()) {
      return;
    }
    // last occurrence of a repeated portalId wins
    var byId = new LinkedHashMap<String, JobAdRow>();
    for (JobAdRow r : chunk) {
      if (byId.put(r.sourceAdId(), r) != null) {
        stats.duplicatesInFile++;
      }
    }
    List<JobAdRow> rows = List.copyOf(byId.values());
    ensureEmployers(c, rows, stats);
    c.commit();
    for (JobAdRow r : rows) {
      if (r.employerIco() == null) {
        stats.adsWithoutEmployerIco++;
      }
      if ((r.wageFrom() != null && r.wageFrom().stripTrailingZeros().scale() > 0)
          || (r.wageTo() != null && r.wageTo().stripTrailingZeros().scale() > 0)) {
        stats.fractionalWages++;
      }
    }
    try {
      int[] counts = processChunk(c, rows, source);
      c.commit();
      stats.adsNew += counts[0];
      stats.adsChanged += counts[1];
      stats.adsUnchanged += counts[2];
    } catch (SQLException batchFailure) {
      c.rollback();
      LOG.info("chunk rejected ({}); retrying row by row", constraintOf(batchFailure));
      for (JobAdRow r : rows) {
        try {
          int[] counts = processChunk(c, List.of(r), source);
          c.commit();
          stats.adsNew += counts[0];
          stats.adsChanged += counts[1];
          stats.adsUnchanged += counts[2];
        } catch (SQLException e) {
          c.rollback();
          stats.reject(constraintOf(e), r.sourceAdId());
        }
      }
    }
  }

  private static String constraintOf(SQLException e) {
    Throwable t = e;
    while (t != null) {
      if (t instanceof PSQLException p && p.getServerErrorMessage() != null) {
        var m = p.getServerErrorMessage();
        if (m.getConstraint() != null) {
          return m.getConstraint();
        }
        return "sqlstate " + p.getSQLState() + ": " + m.getMessage();
      }
      t = t.getCause();
    }
    return e.getClass().getSimpleName() + " (sqlstate " + e.getSQLState() + ")";
  }

  /** Returns {new, changed, unchanged}. Everything in one transaction (caller commits). */
  private int[] processChunk(Connection c, List<JobAdRow> rows, String source) throws SQLException {
    Map<String, String> existing = new HashMap<>();
    try (PreparedStatement ps =
        c.prepareStatement(
            "select source_ad_id, content_hash from job_ad"
                + " where source_code = ? and source_ad_id = any(?)")) {
      ps.setString(1, source);
      ps.setArray(2, c.createArrayOf("text", rows.stream().map(JobAdRow::sourceAdId).toArray()));
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          existing.put(rs.getString(1), rs.getString(2));
        }
      }
    }
    List<JobAdRow> unchanged = new ArrayList<>();
    List<JobAdRow> write = new ArrayList<>();
    int added = 0;
    int changed = 0;
    for (JobAdRow r : rows) {
      String old = existing.get(r.sourceAdId());
      if (old == null) {
        added++;
        write.add(r);
      } else if (old.equals(r.contentHash())) {
        unchanged.add(r);
      } else {
        changed++;
        write.add(r);
      }
    }
    long run = currentRun(c);
    if (!unchanged.isEmpty()) {
      try (PreparedStatement ps =
          c.prepareStatement(
              "update job_ad set last_seen_at = now(), last_seen_run = ?, closed_at = null"
                  + " where source_code = ? and source_ad_id = any(?)")) {
        ps.setLong(1, run);
        ps.setString(2, source);
        ps.setArray(
            3, c.createArrayOf("text", unchanged.stream().map(JobAdRow::sourceAdId).toArray()));
        ps.executeUpdate();
      }
    }
    if (!write.isEmpty()) {
      writeAds(c, write, run, existing.keySet(), source);
    }
    return new int[] {added, changed, unchanged.size()};
  }

  private void writeAds(
      Connection c, List<JobAdRow> write, long run, Set<String> existingIds, String source)
      throws SQLException {
    // jobs (deduplicated by merge key)
    var jobs = new LinkedHashMap<String, JobAdRow>();
    write.forEach(r -> jobs.putIfAbsent(r.mergeKey(), r));
    try (PreparedStatement ps =
        c.prepareStatement(
            "insert into job (employer_ico, title_norm, municipality_code, merge_key)"
                + " values (?,?,?,?) on conflict (merge_key) do nothing")) {
      for (var e : jobs.entrySet()) {
        JobAdRow r = e.getValue();
        ps.setString(1, r.employerIco());
        ps.setString(2, r.titleNorm());
        ps.setString(3, r.jobMunicipalityCode());
        ps.setString(4, e.getKey());
        ps.addBatch();
      }
      ps.executeBatch();
    }
    Map<String, Long> jobIds =
        idMap(c, "select merge_key, id from job where merge_key = any(?)", jobs.keySet());

    String sql =
        """
        insert into job_ad (source_code, source_ad_id, job_id, url, title, employer_ico,
          employer_name, cz_isco, places_count, wage_from, wage_to, wage_unit, hours_per_week,
          shift, education_min, employment_types, languages, description, posted_at, changed_at,
          valid_until, start_date, location_kind, first_seen_run, last_seen_run, content_hash, raw,
          mentions_language)
        values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?::jsonb,?,?,?,?,?,?,?,?,?,?::jsonb,?)
        on conflict (source_code, source_ad_id) do update set job_id = excluded.job_id,
          url = excluded.url, title = excluded.title, employer_ico = excluded.employer_ico,
          employer_name = excluded.employer_name, cz_isco = excluded.cz_isco,
          places_count = excluded.places_count, wage_from = excluded.wage_from,
          wage_to = excluded.wage_to, wage_unit = excluded.wage_unit,
          hours_per_week = excluded.hours_per_week, shift = excluded.shift,
          education_min = excluded.education_min, employment_types = excluded.employment_types,
          languages = excluded.languages, description = excluded.description,
          posted_at = excluded.posted_at, changed_at = excluded.changed_at,
          valid_until = excluded.valid_until, start_date = excluded.start_date,
          location_kind = excluded.location_kind, last_seen_at = now(),
          last_seen_run = excluded.last_seen_run, closed_at = null,
          content_hash = excluded.content_hash, raw = excluded.raw,
          mentions_language = excluded.mentions_language
        """;
    try (PreparedStatement ps = c.prepareStatement(sql)) {
      for (JobAdRow r : write) {
        int i = 1;
        ps.setString(i++, source);
        ps.setString(i++, r.sourceAdId());
        ps.setLong(i++, jobIds.get(r.mergeKey()));
        ps.setString(i++, r.url());
        ps.setString(i++, r.title());
        ps.setString(i++, r.employerIco());
        ps.setString(i++, r.employerName());
        ps.setString(i++, r.czIsco());
        ps.setObject(i++, r.placesCount(), Types.INTEGER);
        ps.setBigDecimal(i++, r.wageFrom());
        ps.setBigDecimal(i++, r.wageTo());
        ps.setString(i++, r.wageUnit());
        ps.setBigDecimal(i++, r.hoursPerWeek());
        ps.setString(i++, r.shift());
        ps.setString(i++, r.educationMin());
        ps.setArray(
            i++,
            r.employmentTypes() == null
                ? null
                : c.createArrayOf("text", r.employmentTypes().toArray()));
        ps.setString(i++, r.languagesJson());
        ps.setString(i++, r.description());
        ps.setObject(i++, r.postedAt(), Types.DATE);
        ps.setTimestamp(i++, r.changedAt() == null ? null : Timestamp.from(r.changedAt()));
        ps.setObject(i++, r.validUntil(), Types.DATE);
        ps.setObject(i++, r.startDate(), Types.DATE);
        ps.setString(i++, r.locationKind());
        ps.setLong(i++, run);
        ps.setLong(i++, run);
        ps.setString(i++, r.contentHash());
        ps.setString(i++, r.rawJson());
        ps.setBoolean(i, r.mentionsLanguage());
        ps.addBatch();
      }
      ps.executeBatch();
    }
    Map<String, Long> adIds =
        idMap(
            c,
            "select source_ad_id, id from job_ad where source_code = '"
                + source
                + "' and source_ad_id = any(?)",
            write.stream().map(JobAdRow::sourceAdId).toList());

    // workplaces: replaced wholesale for written ads
    try (PreparedStatement ps =
        c.prepareStatement("delete from job_ad_location where ad_id = any(?)")) {
      ps.setArray(
          1,
          c.createArrayOf(
              "bigint",
              write.stream()
                  .filter(r -> existingIds.contains(r.sourceAdId()))
                  .map(r -> adIds.get(r.sourceAdId()))
                  .toArray()));
      ps.executeUpdate();
    }
    try (PreparedStatement ps =
        c.prepareStatement(
            "insert into job_ad_location (ad_id, ord, municipality_code, district_code,"
                + " region_code, ruian_address_code, address_text, postal_code, in_area)"
                + " values (?,?,?,?,?,?,?,?,?)")) {
      for (JobAdRow r : write) {
        int ord = 0;
        for (JobAdRow.Location l : r.locations()) {
          ps.setLong(1, adIds.get(r.sourceAdId()));
          ps.setInt(2, ord++);
          ps.setString(3, l.municipalityCode());
          ps.setString(4, l.districtCode());
          ps.setString(5, l.regionCode());
          ps.setString(6, l.ruianAddressCode());
          ps.setString(7, l.addressText());
          ps.setString(8, l.postalCode());
          ps.setBoolean(9, l.inArea());
          ps.addBatch();
        }
      }
      ps.executeBatch();
    }

    // score: a placeholder row; the scorer pass after the load recomputes every flag and the tier
    var language = new HashMap<String, Boolean>();
    write.forEach(r -> language.merge(r.mergeKey(), r.mentionsLanguage(), Boolean::logicalOr));
    try (PreparedStatement ps =
        c.prepareStatement(
            "insert into job_score (job_id, scorer_version, rule_score, mentions_language, tier)"
                + " values (?,?,0,?,?) on conflict (job_id) do update set"
                + " mentions_language = job_score.mentions_language or excluded.mentions_language,"
                + " tier = case when job_score.mentions_language or excluded.mentions_language"
                + " then 1 else 9 end, scored_at = now()")) {
      for (var e : language.entrySet()) {
        ps.setLong(1, jobIds.get(e.getKey()));
        ps.setInt(2, SCORER_VERSION);
        ps.setBoolean(3, e.getValue());
        ps.setInt(4, e.getValue() ? 1 : 9);
        ps.addBatch();
      }
      ps.executeBatch();
    }
  }

  private static Map<String, Long> idMap(
      Connection c, String sql, java.util.Collection<String> keys) throws SQLException {
    var out = new HashMap<String, Long>();
    try (PreparedStatement ps = c.prepareStatement(sql)) {
      ps.setArray(1, c.createArrayOf("text", keys.toArray()));
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          out.put(rs.getString(1), rs.getLong(2));
        }
      }
    }
    return out;
  }

  // ---------------------------------------------------------------- employers

  private boolean inScope(JobAdRow row) {
    return scope == Scope.ALL || row.locations().stream().anyMatch(JobAdRow.Location::inArea);
  }

  /** IČO to employer name, for the ads to be stored, of employers that have no company row. */
  private Map<String, String> unknownEmployers(Path mpsvFile) throws SQLException {
    Map<String, String> named = new TreeMap<>();
    MpsvParser.parse(
        mpsvFile,
        node -> {
          String ico;
          String name;
          if (scope == Scope.ALL) {
            ico = node.path("zamestnavatel").path("ico").asString(null);
            name = node.path("zamestnavatel").path("nazev").asString(null);
          } else {
            JobAdRow row;
            try {
              row = mapper.map(node);
            } catch (MappingException e) {
              return;
            }
            if (!inScope(row)) {
              return;
            }
            ico = row.employerIco();
            name = row.employerName();
          }
          if (ico != null && ICO.matcher(ico).matches()) {
            named.merge(ico, name == null ? "" : name, (old, now) -> old.isEmpty() ? now : old);
          }
        });
    try (Connection c = ds.getConnection();
        Statement st = c.createStatement();
        ResultSet rs = st.executeQuery("select ico from company")) {
      while (rs.next()) {
        named.remove(rs.getString(1));
      }
    }
    named.replaceAll((ico, name) -> name.isEmpty() ? null : name);
    return named;
  }

  /** Counts what the ads of a chunk name that is still unknown after the resolver ran. */
  private void ensureEmployers(Connection c, List<JobAdRow> rows, LoadStats stats)
      throws SQLException {
    Set<String> wanted = new HashSet<>();
    for (JobAdRow r : rows) {
      String ico = r.employerIco();
      if (ico != null && !ICO.matcher(ico).matches()) {
        stats.adsWithMalformedIco++;
        addExample(stats.malformedIcoExamples, r.sourceAdId());
      } else if (ico != null) {
        wanted.add(ico);
      }
    }
    Set<String> known = new HashSet<>();
    try (PreparedStatement ps = c.prepareStatement("select ico from company where ico = any(?)")) {
      ps.setArray(1, c.createArrayOf("text", wanted.toArray()));
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          known.add(rs.getString(1));
        }
      }
    }
    for (JobAdRow r : rows) {
      String ico = r.employerIco();
      if (ico != null && ICO.matcher(ico).matches() && !known.contains(ico)) {
        stats.adsEmployerNotInRes++;
        stats.missingIcos.add(ico);
        addExample(stats.missingIcoExamples, r.sourceAdId());
      }
    }
  }

  private static void addExample(List<String> list, String id) {
    if (list.size() < LoadStats.EXAMPLES) {
      list.add(id);
    }
  }

  static void insertCompanies(Connection c, List<Company> list, String origin, boolean overwrite)
      throws SQLException {
    String conflict =
        overwrite
            ? " on conflict (ico) do update set name = excluded.name, origin = excluded.origin,"
                + " legal_form_code = excluded.legal_form_code,"
                + " legal_form_label = excluded.legal_form_label,"
                + " natural_person = excluded.natural_person, katpo_code = excluded.katpo_code,"
                + " min_employees = excluded.min_employees, max_employees = excluded.max_employees,"
                + " nace = excluded.nace, district_code = excluded.district_code,"
                + " municipality_code = excluded.municipality_code,"
                + " municipality_name = excluded.municipality_name,"
                + " address_text = excluded.address_text, postal_code = excluded.postal_code,"
                + " ruian_address_code = excluded.ruian_address_code, needs_enrichment = false,"
                + " loaded_at = now()"
            : " on conflict (ico) do nothing";
    try (PreparedStatement ps =
        c.prepareStatement(
            "insert into company (ico, name, legal_form_code, legal_form_label, natural_person,"
                + " katpo_code, min_employees, max_employees, nace, district_code,"
                + " municipality_code, municipality_name, address_text, postal_code,"
                + " ruian_address_code, origin) values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)"
                + conflict)) {
      for (Company co : list) {
        int i = 1;
        ps.setString(i++, co.ico());
        ps.setString(i++, co.name());
        ps.setString(i++, co.legalFormCode());
        ps.setString(i++, co.legalFormLabel());
        ps.setBoolean(i++, co.naturalPerson());
        ps.setString(i++, co.katpoCode());
        ps.setInt(i++, co.minEmployees());
        ps.setObject(i++, co.maxEmployees(), Types.INTEGER);
        ps.setString(i++, co.nace());
        ps.setString(i++, co.districtCode());
        ps.setString(i++, co.municipalityCode());
        ps.setString(i++, co.municipalityName());
        ps.setString(i++, co.addressText());
        ps.setString(i++, co.postalCode());
        ps.setString(i++, co.ruianAddressCode());
        ps.setString(i, origin);
        ps.addBatch();
      }
      ps.executeBatch();
    }
  }

  // ---------------------------------------------------------------- runs

  private long runId;

  private long currentRun(Connection c) {
    return runId;
  }

  private long startRun(Connection c, Instant lastModified) throws SQLException {
    try (PreparedStatement ps =
        c.prepareStatement(
            "insert into crawl_run (source_code, source_last_modified) values (?, ?)"
                + " returning id")) {
      ps.setString(1, MPSV);
      ps.setTimestamp(2, lastModified == null ? null : Timestamp.from(lastModified));
      try (ResultSet rs = ps.executeQuery()) {
        rs.next();
        runId = rs.getLong(1);
      }
    }
    c.commit();
    return runId;
  }

  /** Ads of this source not seen in this run are closed; jobs without an open ad are closed. */
  private void closeMissing(Connection c, LoadStats stats) throws SQLException {
    try (PreparedStatement ps =
        c.prepareStatement(
            "update job_ad set closed_at = now() where source_code = ? and closed_at is null"
                + " and last_seen_run <> ?")) {
      ps.setString(1, MPSV);
      ps.setLong(2, runId);
      stats.adsClosed = ps.executeUpdate();
    }
    updateJobStatus(c);
    c.commit();
  }

  /** Jobs with an ad seen in this run are open and seen now; jobs without an open ad are closed. */
  private void updateJobStatus(Connection c) throws SQLException {
    try (Statement st = c.createStatement()) {
      st.executeUpdate(
          "update job set last_seen_at = now(), status = 'open', closed_at = null where id in"
              + " (select job_id from job_ad where last_seen_run = "
              + runId
              + ")");
      st.executeUpdate(
          "update job set status = 'closed', closed_at = now() where status = 'open'"
              + " and not exists (select 1 from job_ad a where a.job_id = job.id"
              + " and a.closed_at is null)");
    }
  }

  private void finishRun(Connection c, LoadStats stats, String status, String error)
      throws SQLException {
    try (PreparedStatement ps =
        c.prepareStatement(
            "update crawl_run set finished_at = now(), status = ?, ads_seen = ?, ads_new = ?,"
                + " ads_changed = ?, ads_closed = ?, http_requests = coalesce(http_requests, 0), error = ?"
                + " where id = ?")) {
      ps.setString(1, status);
      ps.setLong(2, stats.adsSeen);
      ps.setLong(3, stats.adsNew);
      ps.setLong(4, stats.adsChanged);
      ps.setLong(5, stats.adsClosed);
      ps.setString(6, error);
      ps.setLong(7, runId);
      ps.executeUpdate();
    }
    c.commit();
  }
}
