package cz.jobsearcher.store;

import static cz.jobsearcher.store.DataFiles.blankToNull;
import static cz.jobsearcher.store.DataFiles.bool;
import static cz.jobsearcher.store.DataFiles.integer;
import static cz.jobsearcher.store.DataFiles.longVal;
import static cz.jobsearcher.store.DataFiles.str;

import cz.jobsearcher.companies.Company;
import cz.jobsearcher.companies.CompanyListFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

/**
 * Loads the PoC data directory into Postgres with idempotent upserts. Safe to run any number of
 * times; nothing is ever deleted except stale candidate rows of a re-loaded match.
 */
public final class DataExporter {
  private static final Logger LOG = LoggerFactory.getLogger(DataExporter.class);
  private static final int BATCH = 500;
  private static final Pattern ICO_IN_QUERY = Pattern.compile("(?<!\\d)(\\d{8})(?!\\d)");

  private DataExporter() {}

  /** Applies the Flyway migrations (also done by {@link #exportAll}). */
  public static void migrate(DataSource ds) {
    Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();
  }

  /** Migrates, then loads every table; one transaction per table. Returns rows per table. */
  public static ExportReport exportAll(Path dataDir, DataSource ds) {
    migrate(ds);
    var rows = new LinkedHashMap<String, Long>();
    rows.put("company", companies(dataDir, ds));
    rows.put("ares_subject", ares(dataDir, ds));
    var runs = DataFiles.runs(dataDir);
    rows.put("match_run", matchRuns(runs, ds));
    long[] wm = websiteMatches(runs, ds);
    rows.put("website_match", wm[0]);
    rows.put("match_candidate", wm[1]);
    rows.put("search_response", searchResponses(dataDir, ds));
    rows.put("sample_company", samples(dataDir, ds));
    rows.put("ground_truth", groundTruth(dataDir, ds));
    rows.put("validation_report", reports(dataDir, ds));
    rows.put("job_source", jobSources(dataDir, ds));
    rows.forEach((t, n) -> LOG.info("exported {}: {} rows", t, n));
    return new ExportReport(rows);
  }

  /** Compares the database with the files; see {@link VerifyReport}. */
  public static VerifyReport verify(Path dataDir, DataSource ds) {
    return DataVerifier.verify(dataDir, ds);
  }

  // ---------------------------------------------------------------- tables

  private static long companies(Path data, DataSource ds) {
    Path f = DataFiles.companiesFile(data);
    if (!Files.isRegularFile(f)) {
      return 0;
    }
    var byIco = new LinkedHashMap<String, Company>();
    CompanyListFile.read(f).forEach(c -> byIco.put(c.ico(), c));
    String sql =
        """
        insert into company (ico, name, legal_form_code, legal_form_label, natural_person,
          katpo_code, min_employees, max_employees, nace, district_code, municipality_code,
          municipality_name, address_text, postal_code, ruian_address_code)
        values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
        on conflict (ico) do update set name = excluded.name,
          legal_form_code = excluded.legal_form_code, legal_form_label = excluded.legal_form_label,
          natural_person = excluded.natural_person, katpo_code = excluded.katpo_code,
          min_employees = excluded.min_employees, max_employees = excluded.max_employees,
          nace = excluded.nace, district_code = excluded.district_code,
          municipality_code = excluded.municipality_code,
          municipality_name = excluded.municipality_name, address_text = excluded.address_text,
          postal_code = excluded.postal_code, ruian_address_code = excluded.ruian_address_code,
          origin = 'area_list', needs_enrichment = false,
          loaded_at = now()
        """;
    return batch(
        ds,
        sql,
        (ps, add) -> {
          for (Company c : byIco.values()) {
            int i = 1;
            ps.setString(i++, c.ico());
            ps.setString(i++, c.name());
            ps.setString(i++, c.legalFormCode());
            ps.setString(i++, c.legalFormLabel());
            ps.setBoolean(i++, c.naturalPerson());
            ps.setString(i++, c.katpoCode());
            ps.setInt(i++, c.minEmployees());
            ps.setObject(i++, c.maxEmployees(), Types.INTEGER);
            ps.setString(i++, c.nace());
            ps.setString(i++, c.districtCode());
            ps.setString(i++, c.municipalityCode());
            ps.setString(i++, c.municipalityName());
            ps.setString(i++, c.addressText());
            ps.setString(i++, c.postalCode());
            ps.setString(i, c.ruianAddressCode());
            add.run();
          }
        });
  }

  private static long ares(Path data, DataSource ds) {
    Path dir = data.resolve("ares-cache");
    String sql =
        """
        insert into ares_subject (ico, raw, not_found, fetched_at) values (?, ?::jsonb, ?, ?)
        on conflict (ico) do update set raw = excluded.raw, not_found = excluded.not_found,
          fetched_at = excluded.fetched_at, loaded_at = now()
        """;
    var files = new ArrayList<Path>(DataFiles.list(dir, "*.json"));
    files.addAll(DataFiles.list(dir, "*.404"));
    return batch(
        ds,
        sql,
        (ps, add) -> {
          for (Path f : files) {
            String n = f.getFileName().toString();
            boolean nf = n.endsWith(".404");
            ps.setString(1, n.substring(0, n.lastIndexOf('.')));
            ps.setString(2, nf ? null : DataFiles.jsonbSafe(DataFiles.readText(f)));
            ps.setBoolean(3, nf);
            ps.setTimestamp(4, Timestamp.from(DataFiles.mtime(f)));
            add.run();
          }
        });
  }

  private static long matchRuns(List<DataFiles.Run> runs, DataSource ds) {
    String sql =
        """
        insert into match_run (label, kind, matcher_version, stats) values (?, ?, ?, ?::jsonb)
        on conflict (label) do update set kind = excluded.kind,
          matcher_version = excluded.matcher_version, stats = excluded.stats, loaded_at = now()
        """;
    return batch(
        ds,
        sql,
        (ps, add) -> {
          for (var run : runs) {
            var max = new AtomicInteger(-1);
            DataFiles.forEachResult(
                run,
                env -> {
                  Integer v = integer(DataFiles.resultOf(env), "matcherVersion");
                  max.accumulateAndGet(v == null ? 0 : v, Math::max);
                });
            ps.setString(1, run.label());
            ps.setString(2, run.kind());
            ps.setObject(3, max.get() < 0 ? null : max.get(), Types.INTEGER);
            ps.setString(
                4,
                run.runJson() != null && Files.isRegularFile(run.runJson())
                    ? DataFiles.readText(run.runJson())
                    : null);
            add.run();
          }
        });
  }

  private static long[] websiteMatches(List<DataFiles.Run> runs, DataSource ds) {
    String wmSql =
        """
        insert into website_match (run_label, ico, name, website, status, method, source_name,
          evidence_type, evidence_url, http_fetches, searches, search_cache_hits,
          fallback_tlds_tried, matcher_version, elapsed_ms, search_skipped, error, raw)
        values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?::jsonb)
        on conflict (run_label, ico) do update set name = excluded.name,
          website = excluded.website, status = excluded.status, method = excluded.method,
          source_name = excluded.source_name, evidence_type = excluded.evidence_type,
          evidence_url = excluded.evidence_url, http_fetches = excluded.http_fetches,
          searches = excluded.searches, search_cache_hits = excluded.search_cache_hits,
          fallback_tlds_tried = excluded.fallback_tlds_tried,
          matcher_version = excluded.matcher_version, elapsed_ms = excluded.elapsed_ms,
          search_skipped = excluded.search_skipped, error = excluded.error, raw = excluded.raw,
          loaded_at = now()
        """;
    String trimSql = "delete from match_candidate where run_label = ? and ico = ? and ordinal >= ?";
    String candSql =
        """
        insert into match_candidate (run_label, ico, ordinal, domain, source, outcome, final_url,
          redirected_to, evidence_url, evidence_type, source_name, detail)
        values (?,?,?,?,?,?,?,?,?,?,?,?)
        on conflict (run_label, ico, ordinal) do update set domain = excluded.domain,
          source = excluded.source, outcome = excluded.outcome, final_url = excluded.final_url,
          redirected_to = excluded.redirected_to, evidence_url = excluded.evidence_url,
          evidence_type = excluded.evidence_type, source_name = excluded.source_name,
          detail = excluded.detail
        """;
    long matches = 0;
    long cands = 0;
    // Parents and children in two transactions (one per table); matches are read once per run.
    for (var run : runs) {
      var parsed = new LinkedHashMap<String, JsonNode>();
      DataFiles.forEachResult(
          run,
          env -> {
            String ico = str(DataFiles.resultOf(env), "ico");
            if (ico != null) {
              parsed.put(ico, env);
            }
          });
      matches +=
          batch(
              ds,
              wmSql,
              (ps, add) -> {
                for (var env : parsed.values()) {
                  JsonNode r = DataFiles.resultOf(env);
                  int i = 1;
                  ps.setString(i++, run.label());
                  ps.setString(i++, str(r, "ico"));
                  ps.setString(i++, str(r, "name"));
                  ps.setString(i++, str(r, "website"));
                  ps.setString(i++, str(r, "status"));
                  ps.setString(i++, str(r, "method"));
                  ps.setString(i++, str(r, "sourceName"));
                  ps.setString(i++, str(r, "evidenceType"));
                  ps.setString(i++, str(r, "evidenceUrl"));
                  ps.setObject(i++, integer(r, "httpFetches"), Types.INTEGER);
                  ps.setObject(i++, integer(r, "searches"), Types.INTEGER);
                  ps.setObject(i++, integer(r, "searchCacheHits"), Types.INTEGER);
                  ps.setObject(i++, bool(r, "fallbackTldsTried"), Types.BOOLEAN);
                  ps.setObject(i++, integer(r, "matcherVersion"), Types.INTEGER);
                  ps.setObject(i++, longVal(env, "elapsedMs"), Types.BIGINT);
                  ps.setObject(i++, bool(env, "searchSkippedBudget"), Types.BOOLEAN);
                  ps.setString(i++, str(env, "error"));
                  ps.setString(i, env.toString());
                  add.run();
                }
              });
      // Drop candidate rows beyond the new list, then upsert the list.
      batch(
          ds,
          trimSql,
          (ps, add) -> {
            for (var env : parsed.values()) {
              JsonNode r = DataFiles.resultOf(env);
              JsonNode c = r.get("candidates");
              ps.setString(1, run.label());
              ps.setString(2, str(r, "ico"));
              ps.setInt(3, c != null && c.isArray() ? c.size() : 0);
              add.run();
            }
          });
      cands +=
          batch(
              ds,
              candSql,
              (ps, add) -> {
                for (var env : parsed.values()) {
                  JsonNode r = DataFiles.resultOf(env);
                  JsonNode c = r.get("candidates");
                  if (c == null || !c.isArray()) {
                    continue;
                  }
                  int ord = 0;
                  for (JsonNode a : c) {
                    int i = 1;
                    ps.setString(i++, run.label());
                    ps.setString(i++, str(r, "ico"));
                    ps.setInt(i++, ord++);
                    ps.setString(i++, str(a, "domain"));
                    ps.setString(i++, str(a, "source"));
                    ps.setString(i++, str(a, "outcome"));
                    ps.setString(i++, str(a, "finalUrl"));
                    ps.setString(i++, str(a, "redirectedToDomain"));
                    ps.setString(i++, str(a, "evidenceUrl"));
                    ps.setString(i++, str(a, "evidenceType"));
                    ps.setString(i++, str(a, "sourceName"));
                    ps.setString(i, str(a, "detail"));
                    add.run();
                  }
                }
              });
    }
    return new long[] {matches, cands};
  }

  static String icoOfQuery(String query) {
    if (query == null) {
      return null;
    }
    Matcher m = ICO_IN_QUERY.matcher(query);
    return m.find() ? m.group(1) : null;
  }

  private static long searchResponses(Path data, DataSource ds) {
    String sql =
        """
        insert into search_response (cache_set, provider, query_hash, normalised_query, ico,
          hit_count, raw, file_sha256, fetched_at, source_file)
        values (?,?,?,?,?,?,?::jsonb,?,?,?)
        on conflict (cache_set, provider, query_hash) do update set
          normalised_query = excluded.normalised_query, ico = excluded.ico,
          hit_count = excluded.hit_count, raw = excluded.raw, file_sha256 = excluded.file_sha256,
          fetched_at = excluded.fetched_at, source_file = excluded.source_file,
          loaded_at = now()
        """;
    var files = DataFiles.searchFiles(data);
    return batch(
        ds,
        sql,
        (ps, add) -> {
          for (var f : files) {
            String text = DataFiles.readText(f.path());
            JsonNode n = DataFiles.MAPPER.readTree(text);
            String q = str(n, "query");
            // phase2 files are {"query", "response": <raw Brave JSON>}: the matcher's cache
            // stores the normalised query and parsed hits; here the hits are the web results
            boolean phase2 = f.sourceFile() != null;
            JsonNode hits = phase2 ? n.path("response").path("web").path("results") : n.get("hits");
            ps.setString(1, f.cacheSet());
            ps.setString(2, f.provider());
            ps.setString(3, f.queryHash());
            ps.setString(4, phase2 ? DataFiles.normaliseQuery(q) : q);
            ps.setString(5, phase2 ? null : icoOfQuery(q));
            ps.setObject(6, hits != null && hits.isArray() ? hits.size() : null, Types.INTEGER);
            ps.setString(7, DataFiles.jsonbSafe(text));
            ps.setString(8, DataFiles.sha256(f.path()));
            ps.setTimestamp(9, Timestamp.from(DataFiles.mtime(f.path())));
            ps.setString(10, f.sourceFile());
            add.run();
          }
        });
  }

  private static long samples(Path data, DataSource ds) {
    String sql =
        """
        insert into sample_company (sample_set, ico, res_name, ares_name, ares_active, legal_form,
          natural_person, band, address) values (?,?,?,?,?,?,?,?,?)
        on conflict (sample_set, ico) do update set res_name = excluded.res_name,
          ares_name = excluded.ares_name, ares_active = excluded.ares_active,
          legal_form = excluded.legal_form, natural_person = excluded.natural_person,
          band = excluded.band, address = excluded.address, loaded_at = now()
        """;
    return batch(
        ds,
        sql,
        (ps, add) -> {
          for (var set : DataFiles.sampleSets(data)) {
            Path f = set.dir().resolve("sample.csv");
            if (!Files.isRegularFile(f)) {
              continue;
            }
            var rows = new LinkedHashMap<String, Map<String, String>>();
            Csv.read(f).forEach(r -> rows.put(r.get("ico"), r));
            for (var r : rows.values()) {
              ps.setString(1, set.name());
              ps.setString(2, r.get("ico"));
              ps.setString(3, blankToNull(r.get("res_name")));
              ps.setString(4, blankToNull(r.get("ares_name")));
              ps.setObject(5, parseBool(r.get("ares_active")), Types.BOOLEAN);
              ps.setString(6, blankToNull(r.get("legal_form")));
              ps.setObject(7, parseBool(r.get("natural_person")), Types.BOOLEAN);
              ps.setString(8, blankToNull(r.get("band")));
              ps.setString(9, blankToNull(r.get("address")));
              add.run();
            }
          }
        });
  }

  private static Boolean parseBool(String s) {
    return s == null || s.isBlank() ? null : Boolean.parseBoolean(s.trim());
  }

  /**
   * Truth rows keyed by "sample_set/ico": per set truth-*.csv in name order, then sample.csv; the
   * first labelled row wins. source_file is relative to validation/ ("fresh/truth-part1.csv").
   */
  static Map<String, Map<String, String>> truthRows(Path data) {
    var out = new TreeMap<String, Map<String, String>>();
    for (var set : DataFiles.sampleSets(data)) {
      var files = new ArrayList<Path>(DataFiles.list(set.dir(), "truth-*.csv"));
      if (Files.isRegularFile(set.dir().resolve("sample.csv"))) {
        files.add(set.dir().resolve("sample.csv"));
      }
      for (Path f : files) {
        for (var r : Csv.read(f)) {
          String ico = r.get("ico");
          String status = blankToNull(r.get("truth_status"));
          String key = set.name() + "/" + ico;
          if (ico == null || ico.isBlank() || status == null || out.containsKey(key)) {
            continue;
          }
          var m = new LinkedHashMap<>(r);
          m.put("sample_set", set.name());
          m.put("source_file", set.prefix() + f.getFileName());
          out.put(key, m);
        }
      }
    }
    return out;
  }

  private static long groundTruth(Path data, DataSource ds) {
    var rows = truthRows(data);
    String sql =
        """
        insert into ground_truth (sample_set, ico, name, address, true_website, truth_status,
          evidence_url, notes, source_file) values (?,?,?,?,?,?,?,?,?)
        on conflict (sample_set, ico) do update set name = excluded.name,
          address = excluded.address, true_website = excluded.true_website,
          truth_status = excluded.truth_status, evidence_url = excluded.evidence_url,
          notes = excluded.notes, source_file = excluded.source_file, loaded_at = now()
        """;
    return batch(
        ds,
        sql,
        (ps, add) -> {
          for (var r : rows.values()) {
            String name = blankToNull(r.get("name"));
            ps.setString(1, r.get("sample_set"));
            ps.setString(2, r.get("ico"));
            ps.setString(3, name != null ? name : blankToNull(r.get("res_name")));
            ps.setString(4, blankToNull(r.get("address")));
            ps.setString(5, blankToNull(r.get("true_website")));
            ps.setString(6, r.get("truth_status").trim());
            ps.setString(7, blankToNull(r.get("truth_evidence_url")));
            ps.setString(8, blankToNull(r.get("truth_notes")));
            ps.setString(9, r.get("source_file"));
            add.run();
          }
        });
  }

  private static long reports(Path data, DataSource ds) {
    var files = DataFiles.reportFiles(data);
    String sql =
        """
        insert into validation_report (label, markdown, file_mtime) values (?,?,?)
        on conflict (label) do update set markdown = excluded.markdown,
          file_mtime = excluded.file_mtime, loaded_at = now()
        """;
    return batch(
        ds,
        sql,
        (ps, add) -> {
          for (var e : files.entrySet()) {
            ps.setString(1, e.getKey());
            ps.setString(2, DataFiles.readText(e.getValue()));
            ps.setTimestamp(3, Timestamp.from(DataFiles.mtime(e.getValue())));
            add.run();
          }
        });
  }

  /** Columns of phase2/job-sources.csv, in file order (also the table's columns). */
  static final List<String> JOB_SOURCE_COLUMNS =
      List.of(
          "host",
          "type",
          "found_via",
          "region_page_url",
          "region_ad_count",
          "robots_allows_listing",
          "terms_url",
          "terms_verdict",
          "terms_quote",
          "machine_access",
          "shows_employer_name",
          "shows_ico",
          "original_or_aggregator",
          "active",
          "notes");

  /** Rows of the job-source catalogue by host (the last row of a duplicated host wins). */
  static Map<String, Map<String, String>> jobSourceRows(Path data) {
    Path f = DataFiles.jobSourcesFile(data);
    var out = new TreeMap<String, Map<String, String>>();
    if (Files.isRegularFile(f)) {
      for (var r : Csv.read(f)) {
        String host = r.get("host");
        if (host != null && !host.isBlank()) {
          out.put(host.trim(), r);
        }
      }
    }
    return out;
  }

  private static long jobSources(Path data, DataSource ds) {
    var rows = jobSourceRows(data);
    String cols = String.join(", ", JOB_SOURCE_COLUMNS);
    String marks = String.join(",", java.util.Collections.nCopies(JOB_SOURCE_COLUMNS.size(), "?"));
    String updates =
        JOB_SOURCE_COLUMNS.stream()
            .skip(1)
            .map(c -> c + " = excluded." + c)
            .collect(java.util.stream.Collectors.joining(", "));
    String sql =
        "insert into job_source ("
            + cols
            + ") values ("
            + marks
            + ") on conflict (host) do update set "
            + updates
            + ", loaded_at = now()";
    return batch(
        ds,
        sql,
        (ps, add) -> {
          for (var e : rows.entrySet()) {
            ps.setString(1, e.getKey());
            for (int i = 1; i < JOB_SOURCE_COLUMNS.size(); i++) {
              ps.setString(i + 1, blankToNull(e.getValue().get(JOB_SOURCE_COLUMNS.get(i))));
            }
            add.run();
          }
        });
  }

  // ---------------------------------------------------------------- jdbc

  @FunctionalInterface
  private interface Filler {
    /** Binds parameters on ps and calls {@code add} after each complete row. */
    void fill(PreparedStatement ps, Runnable add) throws SQLException;
  }

  /**
   * Runs the statement once per row the filler adds, in one transaction, flushing every {@value
   * #BATCH} rows. Returns the number of rows.
   */
  private static long batch(DataSource ds, String sql, Filler filler) {
    try (Connection c = ds.getConnection()) {
      c.setAutoCommit(false);
      try (PreparedStatement ps = c.prepareStatement(sql)) {
        long[] n = {0, 0};
        Runnable add =
            () -> {
              try {
                ps.addBatch();
                n[0]++;
                if (++n[1] >= BATCH) {
                  ps.executeBatch();
                  n[1] = 0;
                }
              } catch (SQLException e) {
                throw new IllegalStateException(e);
              }
            };
        filler.fill(ps, add);
        if (n[1] > 0) {
          ps.executeBatch();
        }
        c.commit();
        return n[0];
      } catch (SQLException | RuntimeException e) {
        c.rollback();
        throw e;
      }
    } catch (SQLException e) {
      throw new IllegalStateException("export failed: " + e.getMessage(), e);
    }
  }
}
