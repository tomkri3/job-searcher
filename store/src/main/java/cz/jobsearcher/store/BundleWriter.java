package cz.jobsearcher.store;

import cz.jobsearcher.companies.Company;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Rebuilds the data-directory file layout from the database as a zip bundle: the inverse of {@link
 * DataExporter#exportAll} + upload. Streams row by row, in one read-only snapshot transaction.
 *
 * <p>Content is equal, not always byte-identical: JSON comes back from {@code jsonb} (key order and
 * whitespace normalised, so compare JSON-equal), results are ordered by IČO, and a file the
 * exporter dropped (a truth row that lost to an earlier label, a duplicate IČO) is not recreated.
 * File times of the ARES and search files are set to {@code fetched_at}.
 */
public final class BundleWriter {
  private static final Logger LOG = LoggerFactory.getLogger(BundleWriter.class);
  private static final int FETCH = 500;

  private static final List<String> SAMPLE_HEADER =
      List.of(
          "ico",
          "res_name",
          "ares_name",
          "ares_active",
          "legal_form",
          "natural_person",
          "band",
          "address",
          "true_website",
          "truth_status",
          "truth_evidence_url",
          "truth_notes");
  private static final List<String> TRUTH_HEADER =
      List.of(
          "ico",
          "name",
          "address",
          "true_website",
          "truth_status",
          "truth_evidence_url",
          "truth_notes");

  private final ZipOutputStream zip;
  private final Set<String> names = new HashSet<>();
  private int entries;
  private long bytes;
  private int skipped;

  private BundleWriter(OutputStream out) {
    this.zip = new ZipOutputStream(out);
  }

  /** Writes the bundle to {@code out} (not closed). Returns entries and bytes written. */
  public static DataBundle.Summary write(DataSource ds, OutputStream out) {
    var w = new BundleWriter(out);
    try (Connection c = ds.getConnection()) {
      boolean auto = c.getAutoCommit();
      c.setAutoCommit(false);
      try {
        c.setReadOnly(true);
        c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
        w.companies(c);
        w.ares(c);
        w.runs(c);
        w.searchResponses(c);
        w.sample(c);
        w.truth(c);
        w.reports(c);
        w.jobSources(c);
        w.zip.finish();
      } finally {
        c.rollback();
        c.setReadOnly(false);
        c.setAutoCommit(auto);
      }
    } catch (SQLException e) {
      throw new IllegalStateException("bundle failed: " + e.getMessage(), e);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    if (w.skipped > 0) {
      LOG.warn("{} database rows not bundled (name not in the bundle layout)", w.skipped);
    }
    return new DataBundle.Summary(w.entries, w.bytes);
  }

  // ---------------------------------------------------------------- tables

  private void companies(Connection c) throws SQLException, IOException {
    var lines = new LazyEntry("companies/companies.jsonl", null, false);
    query(
        c,
        "select ico, name, legal_form_code, legal_form_label, natural_person, katpo_code,"
            + " min_employees, max_employees, nace, district_code, municipality_code,"
            + " municipality_name, address_text, postal_code, ruian_address_code from company"
            + " order by ico",
        rs -> {
          var co =
              new Company(
                  rs.getString(1),
                  rs.getString(2),
                  rs.getString(3),
                  rs.getString(4),
                  rs.getBoolean(5),
                  rs.getString(6),
                  rs.getInt(7),
                  (Integer) rs.getObject(8),
                  rs.getString(9),
                  rs.getString(10),
                  rs.getString(11),
                  rs.getString(12),
                  rs.getString(13),
                  rs.getString(14),
                  rs.getString(15));
          lines.write(DataFiles.MAPPER.writeValueAsString(co) + "\n");
        });
    lines.close();
  }

  private void ares(Connection c) throws SQLException {
    query(
        c,
        "select ico, raw::text, not_found, fetched_at from ares_subject order by ico",
        rs -> {
          boolean nf = rs.getBoolean(3);
          file(
              "ares-cache/" + rs.getString(1) + (nf ? ".404" : ".json"),
              nf || rs.getString(2) == null ? "" : rs.getString(2),
              rs.getTimestamp(4));
        });
  }

  private void runs(Connection c) throws SQLException, IOException {
    record Run(String label, String kind, String stats) {}
    var runs = new ArrayList<Run>();
    query(
        c,
        "select label, kind, stats::text from match_run order by label",
        rs -> runs.add(new Run(rs.getString(1), rs.getString(2), rs.getString(3))));
    for (Run run : runs) {
      if ("latest-cache".equals(run.kind())) {
        query(
            c,
            "select ico, raw::text from website_match where run_label = ? order by ico",
            rs ->
                file(run.label() + "/results/" + rs.getString(1) + ".json", rs.getString(2), null),
            run.label());
        continue;
      }
      String dir =
          "validation-root".equals(run.label()) ? "validation" : "validation/" + run.label();
      if (run.stats() != null) {
        file(dir + "/run.json", run.stats(), null);
      }
      var lines = new LazyEntry(dir + "/results.jsonl", null, true);
      query(
          c,
          "select raw::text from website_match where run_label = ? order by ico",
          rs -> lines.write(rs.getString(1) + "\n"),
          run.label());
      lines.close();
    }
  }

  private void searchResponses(Connection c) throws SQLException {
    query(
        c,
        "select cache_set, provider, query_hash, raw::text, fetched_at from search_response"
            + " where source_file is null order by cache_set, provider, query_hash",
        rs ->
            file(
                rs.getString(1) + "/search/" + rs.getString(2) + "/" + rs.getString(3) + ".json",
                rs.getString(4),
                rs.getTimestamp(5)));
    // phase2 aggregator searches keep their file number
    query(
        c,
        "select source_file, raw::text, fetched_at from search_response where cache_set = ?"
            + " and source_file is not null order by source_file",
        rs ->
            file(
                "phase2/aggregator-search/" + rs.getString(1) + ".json",
                rs.getString(2),
                rs.getTimestamp(3)),
        DataFiles.PHASE2_SEARCH_SET);
  }

  /** sample.csv of every set: the sample rows plus the truth labels that came from that file. */
  private void sample(Connection c) throws SQLException, IOException {
    LazyEntry[] current = {null};
    String[] currentSet = {null};
    query(
        c,
        "select s.sample_set, s.ico, s.res_name, s.ares_name, s.ares_active, s.legal_form,"
            + " s.natural_person, s.band, s.address, g.true_website, g.truth_status,"
            + " g.evidence_url, g.notes from sample_company s left join ground_truth g on"
            + " g.sample_set = s.sample_set and g.ico = s.ico and g.source_file = case when"
            + " s.sample_set = 'original' then 'sample.csv' else s.sample_set || '/sample.csv'"
            + " end order by s.sample_set, s.ico",
        rs -> {
          String set = rs.getString(1);
          if (!set.equals(currentSet[0])) {
            if (current[0] != null) {
              current[0].close();
            }
            currentSet[0] = set;
            String dir = "original".equals(set) ? "validation/" : "validation/" + set + "/";
            current[0] = new LazyEntry(dir + "sample.csv", Csv.line(SAMPLE_HEADER), false);
          }
          var f = new ArrayList<String>();
          for (int i = 2; i <= 13; i++) {
            f.add(rs.getString(i));
          }
          f.set(3, bool(rs, 5));
          f.set(5, bool(rs, 7));
          current[0].write(Csv.line(f));
        });
    if (current[0] != null) {
      current[0].close();
    }
  }

  private static String bool(ResultSet rs, int i) throws SQLException {
    boolean v = rs.getBoolean(i);
    return rs.wasNull() ? null : Boolean.toString(v);
  }

  /** One truth-*.csv per source file; sample.csv labels are written with the sample. */
  private void truth(Connection c) throws SQLException, IOException {
    LazyEntry[] current = {null};
    String[] currentSource = {null};
    query(
        c,
        "select source_file, ico, name, address, true_website, truth_status, evidence_url, notes"
            + " from ground_truth where source_file <> 'sample.csv' and"
            + " source_file not like '%/sample.csv' order by source_file, ico",
        rs -> {
          String src = rs.getString(1);
          if (!src.equals(currentSource[0])) {
            if (current[0] != null) {
              current[0].close();
            }
            currentSource[0] = src;
            current[0] = new LazyEntry("validation/" + src, Csv.line(TRUTH_HEADER), false);
          }
          var f = new ArrayList<String>();
          for (int i = 2; i <= 8; i++) {
            f.add(rs.getString(i));
          }
          current[0].write(Csv.line(f));
        });
    if (current[0] != null) {
      current[0].close();
    }
  }

  private void reports(Connection c) throws SQLException {
    query(
        c,
        "select label, markdown, file_mtime from validation_report order by label",
        rs -> {
          // label "fresh/chrome" is validation/fresh/report-chrome.md
          String label = rs.getString(1);
          int slash = label.lastIndexOf('/');
          file(
              "validation/"
                  + label.substring(0, slash + 1)
                  + "report-"
                  + label.substring(slash + 1)
                  + ".md",
              rs.getString(2),
              rs.getTimestamp(3));
        });
  }

  private void jobSources(Connection c) throws SQLException, IOException {
    var lines =
        new LazyEntry("phase2/job-sources.csv", Csv.line(DataExporter.JOB_SOURCE_COLUMNS), false);
    query(
        c,
        "select "
            + String.join(", ", DataExporter.JOB_SOURCE_COLUMNS)
            + " from job_source order by host",
        rs -> {
          var f = new ArrayList<String>();
          for (int i = 1; i <= DataExporter.JOB_SOURCE_COLUMNS.size(); i++) {
            f.add(rs.getString(i));
          }
          lines.write(Csv.line(f));
        });
    lines.close();
  }

  // ---------------------------------------------------------------- zip

  /** A single entry that is opened on its first line (or with {@code header}, even if empty). */
  private final class LazyEntry {
    private final String name;
    private final String header;
    private final boolean alwaysCreate;
    private boolean open;
    private boolean usable = true;

    LazyEntry(String name, String header, boolean alwaysCreate) {
      this.alwaysCreate = alwaysCreate;
      this.name = name;
      this.header = header;
    }

    void write(String text) throws IOException {
      if (!open) {
        usable = admit(name);
        open = true;
        if (usable) {
          zip.putNextEntry(new ZipEntry(name));
          if (header != null) {
            raw(header);
          }
        }
      }
      if (usable) {
        raw(text);
      }
    }

    void close() throws IOException {
      if (!open && alwaysCreate) {
        write(""); // a header-only (or empty) file
      }
      if (open && usable) {
        zip.closeEntry();
        entries++;
      }
      open = false;
    }

    private void raw(String s) throws IOException {
      byte[] b = s.getBytes(StandardCharsets.UTF_8);
      zip.write(b);
      bytes += b.length;
    }
  }

  private void file(String name, String content, Timestamp time) {
    if (!admit(name)) {
      return;
    }
    try {
      var e = new ZipEntry(name);
      if (time != null) {
        e.setLastModifiedTime(java.nio.file.attribute.FileTime.from(time.toInstant()));
      }
      zip.putNextEntry(e);
      byte[] b = content.getBytes(StandardCharsets.UTF_8);
      zip.write(b);
      zip.closeEntry();
      entries++;
      bytes += b.length;
    } catch (IOException ex) {
      throw new UncheckedIOException(ex);
    }
  }

  private boolean admit(String name) {
    if (!DataBundle.isAllowedPath(name) || !names.add(name)) {
      skipped++;
      return false;
    }
    return true;
  }

  // ---------------------------------------------------------------- jdbc

  @FunctionalInterface
  private interface RowHandler {
    void row(ResultSet rs) throws SQLException, IOException;
  }

  private static void query(Connection c, String sql, RowHandler h, Object... params)
      throws SQLException {
    try (PreparedStatement ps = c.prepareStatement(sql)) {
      ps.setFetchSize(FETCH);
      for (int i = 0; i < params.length; i++) {
        ps.setObject(i + 1, params[i]);
      }
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          h.row(rs);
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
