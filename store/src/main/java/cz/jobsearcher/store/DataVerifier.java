package cz.jobsearcher.store;

import static cz.jobsearcher.store.DataFiles.str;

import cz.jobsearcher.companies.Company;
import cz.jobsearcher.companies.CompanyListFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

/** Row counts against the files, and byte-for-content comparison of raw JSON tables. */
final class DataVerifier {
  private static final Logger LOG = LoggerFactory.getLogger(DataVerifier.class);

  private DataVerifier() {}

  static VerifyReport verify(Path data, DataSource ds) {
    var expected = new LinkedHashMap<String, Long>();
    var problems = new ArrayList<String>();

    Path cf = DataFiles.companiesFile(data);
    expected.put(
        "company",
        Files.isRegularFile(cf)
            ? CompanyListFile.read(cf).stream().map(Company::ico).distinct().count()
            : 0L);

    Path ares = data.resolve("ares-cache");
    var aresFiles = new HashMap<String, Path>();
    DataFiles.list(ares, "*.json").forEach(p -> aresFiles.put(stem(p), p));
    var aresMarkers = new HashSet<String>();
    DataFiles.list(ares, "*.404")
        .forEach(p -> {
          aresFiles.putIfAbsent(stem(p), p);
          aresMarkers.add(stem(p));
        });
    expected.put("ares_subject", (long) aresFiles.size());

    var runs = DataFiles.runs(data);
    expected.put("match_run", (long) runs.size());
    long matches = 0;
    long cands = 0;
    var perRun = new LinkedHashMap<String, Long>();
    for (var run : runs) {
      var seen = new HashSet<String>();
      long[] c = {0};
      DataFiles.forEachResult(
          run,
          env -> {
            JsonNode r = DataFiles.resultOf(env);
            String ico = str(r, "ico");
            if (ico != null && seen.add(ico)) {
              JsonNode cs = r.get("candidates");
              c[0] += cs != null && cs.isArray() ? cs.size() : 0;
            }
          });
      // duplicated icos: the exporter keeps the last; candidate count of the kept one may differ
      perRun.put(run.label(), (long) seen.size());
      matches += seen.size();
      cands += lastCandidateCount(run);
    }
    expected.put("website_match", matches);
    expected.put("match_candidate", cands);

    var searchFiles = DataFiles.searchFiles(data);
    expected.put("search_response", (long) searchFiles.size());
    expected.put("sample_company", sampleCount(data));
    expected.put("ground_truth", (long) DataExporter.truthRows(data).size());
    expected.put("validation_report", (long) DataFiles.reportFiles(data).size());
    var jobSources = DataExporter.jobSourceRows(data);
    expected.put("job_source", (long) jobSources.size());

    var actual = new LinkedHashMap<String, Long>();
    try (Connection c = ds.getConnection()) {
      for (String t : expected.keySet()) {
        actual.put(t, count(c, "select count(*) from " + t));
      }
      try (Statement st = c.createStatement();
          ResultSet rs =
              st.executeQuery("select run_label, count(*) from website_match group by 1")) {
        var dbPerRun = new HashMap<String, Long>();
        while (rs.next()) {
          dbPerRun.put(rs.getString(1), rs.getLong(2));
        }
        perRun.forEach((label, n) -> {
          long have = dbPerRun.getOrDefault(label, 0L);
          if (have != n) {
            problems.add("website_match run " + label + ": files " + n + ", db " + have);
          }
        });
      }
      expected.forEach((t, n) -> {
        if (!n.equals(actual.get(t))) {
          problems.add("count " + t + ": files " + n + ", db " + actual.get(t));
        }
      });

      compareRaw(
          c,
          "select cache_set || '/' || provider || '/' || query_hash, raw::text, file_sha256 from"
              + " search_response",
          "search_response",
          searchFiles.stream()
              .collect(
                  java.util.stream.Collectors.toMap(
                      DataFiles.SearchFile::key, DataFiles.SearchFile::path)),
          true,
          problems);
      compareJobSources(c, jobSources, problems);
      var aresJson = new HashMap<String, Path>();
      aresFiles.forEach((k, p) -> {
        if (!aresMarkers.contains(k) || p.toString().endsWith(".json")) {
          aresJson.put(k, p);
        }
      });
      compareRaw(
          c,
          "select ico, raw::text, null from ares_subject where raw is not null",
          "ares_subject",
          aresJson,
          false,
          problems);
    } catch (SQLException e) {
      throw new IllegalStateException("verify failed: " + e.getMessage(), e);
    }
    var report = new VerifyReport(expected, actual, List.copyOf(problems));
    if (report.ok()) {
      LOG.info("verify OK: {}", actual);
    } else {
      problems.forEach(p -> LOG.error("verify mismatch: {}", p));
    }
    return report;
  }

  /** Every column of every catalogue row (blank is null), not only the row count. */
  private static void compareJobSources(
      Connection c, Map<String, Map<String, String>> files, List<String> problems)
      throws SQLException {
    var remaining = new HashSet<>(files.keySet());
    try (Statement st = c.createStatement();
        ResultSet rs =
            st.executeQuery(
                "select "
                    + String.join(", ", DataExporter.JOB_SOURCE_COLUMNS)
                    + " from job_source")) {
      while (rs.next()) {
        String host = rs.getString(1);
        var row = files.get(host);
        if (row == null) {
          continue; // extra db rows are reported by the count check
        }
        remaining.remove(host);
        for (int i = 2; i <= DataExporter.JOB_SOURCE_COLUMNS.size(); i++) {
          String col = DataExporter.JOB_SOURCE_COLUMNS.get(i - 1);
          if (!java.util.Objects.equals(rs.getString(i), DataFiles.blankToNull(row.get(col)))) {
            problems.add("job_source " + host + ": column " + col + " differs from the file");
          }
        }
      }
    }
    remaining.stream()
        .sorted()
        .forEach(h -> problems.add("job_source " + h + ": row of the file not in db"));
  }

  private static long lastCandidateCount(DataFiles.Run run) {
    var last = new LinkedHashMap<String, Integer>();
    DataFiles.forEachResult(
        run,
        env -> {
          JsonNode r = DataFiles.resultOf(env);
          String ico = str(r, "ico");
          JsonNode cs = r.get("candidates");
          if (ico != null) {
            last.put(ico, cs != null && cs.isArray() ? cs.size() : 0);
          }
        });
    return last.values().stream().mapToLong(Integer::longValue).sum();
  }

  private static long sampleCount(Path data) {
    long n = 0;
    for (var set : DataFiles.sampleSets(data)) {
      Path f = set.dir().resolve("sample.csv");
      if (Files.isRegularFile(f)) {
        n += Csv.read(f).stream().map(r -> r.get("ico")).distinct().count();
      }
    }
    return n;
  }

  private static String stem(Path p) {
    String n = p.getFileName().toString();
    return n.substring(0, n.lastIndexOf('.'));
  }

  private static long count(Connection c, String sql) throws SQLException {
    try (Statement st = c.createStatement();
        ResultSet rs = st.executeQuery(sql)) {
      rs.next();
      return rs.getLong(1);
    }
  }

  /** Streams db rows (key, json text, sha) and compares each with its file's JSON content. */
  private static void compareRaw(
      Connection c,
      String sql,
      String table,
      Map<String, Path> files,
      boolean compareSha,
      List<String> problems)
      throws SQLException {
    var remaining = new HashSet<>(files.keySet());
    boolean oldAuto = c.getAutoCommit();
    c.setAutoCommit(false);
    try (Statement st = c.createStatement()) {
      st.setFetchSize(200);
      try (ResultSet rs = st.executeQuery(sql)) {
        while (rs.next()) {
          String key = rs.getString(1);
          Path f = files.get(key);
          if (f == null) {
            continue; // extra db rows are reported by the count check
          }
          remaining.remove(key);
          JsonNode dbJson = DataFiles.MAPPER.readTree(rs.getString(2));
          JsonNode fileJson = DataFiles.MAPPER.readTree(DataFiles.jsonbSafe(DataFiles.readText(f)));
          if (!dbJson.equals(fileJson)) {
            problems.add(table + " " + key + ": JSON content differs from " + f);
          } else if (compareSha && !DataFiles.sha256(f).equals(rs.getString(3))) {
            problems.add(table + " " + key + ": file changed since load (sha256 differs)");
          }
        }
      }
    } finally {
      c.rollback();
      c.setAutoCommit(oldAuto);
    }
    Set<String> missing = remaining;
    missing.stream()
        .sorted()
        .forEach(k -> problems.add(table + " " + k + ": file " + files.get(k) + " not in db"));
  }
}
