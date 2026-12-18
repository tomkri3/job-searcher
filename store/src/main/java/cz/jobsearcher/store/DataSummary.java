package cz.jobsearcher.store;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;

/** Row counts of the store tables. */
public final class DataSummary {
  /** The store tables, in load order. */
  public static final List<String> TABLES =
      List.of(
          "company",
          "ares_subject",
          "match_run",
          "website_match",
          "match_candidate",
          "search_response",
          "sample_company",
          "ground_truth",
          "validation_report",
          "job_source");

  private DataSummary() {}

  /** Rows per table; the schema must exist (see {@link DataExporter#migrate}). */
  public static Map<String, Long> counts(DataSource ds) {
    var out = new LinkedHashMap<String, Long>();
    try (Connection c = ds.getConnection();
        Statement st = c.createStatement()) {
      for (String t : TABLES) {
        try (ResultSet rs = st.executeQuery("select count(*) from " + t)) {
          rs.next();
          out.put(t, rs.getLong(1));
        }
      }
    } catch (SQLException e) {
      throw new IllegalStateException("summary failed: " + e.getMessage(), e);
    }
    return out;
  }
}
