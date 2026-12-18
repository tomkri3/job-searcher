package cz.jobsearcher.jobs;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Scores every open job with {@link RuleScorer}, from its newest open listing, and writes {@code
 * job_score}. {@code mentions_language} (set by the loader) decides tier 1.
 */
public final class JobScorer {
  private static final Logger LOG = LoggerFactory.getLogger(JobScorer.class);
  private static final int BATCH = 1000;

  private final RuleScorer scorer;
  private final LanguageMatch language;

  public JobScorer(ScoringConfig config, LanguageMatch language) {
    this.scorer = new RuleScorer(config);
    this.language = language;
  }

  /**
   * Recomputes the language flags with the current {@link LanguageMatch}, then scores. Every open
   * ad gets {@code job_ad.mentions_language} from its stored title, description and languages json
   * (content_hash and change tracking are not touched); every open job's {@code
   * job_score.mentions_language} is true when any of its open ads is flagged, replacing the old
   * value.
   */
  public void refreshLanguageFlags(Connection c) throws SQLException {
    String select =
        "select a.id, a.title, a.description, a.languages::text, a.mentions_language"
            + " from job_ad a join job j on j.id = a.job_id"
            + " where a.closed_at is null and j.status = 'open'";
    try (Statement st = c.createStatement();
        PreparedStatement up =
            c.prepareStatement("update job_ad set mentions_language = ? where id = ?")) {
      st.setFetchSize(2000);
      int n = 0;
      try (ResultSet rs = st.executeQuery(select)) {
        while (rs.next()) {
          boolean now = language.matches(rs.getString(2), rs.getString(3), rs.getString(4));
          boolean old = rs.getBoolean(5);
          if (rs.wasNull() || old != now) {
            up.setBoolean(1, now);
            up.setLong(2, rs.getLong(1));
            up.addBatch();
            if (++n % BATCH == 0) {
              up.executeBatch();
            }
          }
        }
      }
      up.executeBatch();
    }
    try (Statement st = c.createStatement()) {
      st.executeUpdate(
          "update job_score s set mentions_language = exists (select 1 from job_ad a"
              + " where a.job_id = s.job_id and a.closed_at is null and a.mentions_language)"
              + " from job j where j.id = s.job_id and j.status = 'open'");
    }
  }

  /** Returns the number of jobs scored. Does not commit. */
  public int scoreOpenJobs(Connection c) throws SQLException {
    refreshLanguageFlags(c);
    String select =
        "select j.id, n.title, n.description, n.cz_isco, s.mentions_language"
            + " from job j join job_score s on s.job_id = j.id"
            + " join lateral (select a.title, a.description, a.cz_isco from job_ad a"
            + "   where a.job_id = j.id and a.closed_at is null"
            + "   order by a.posted_at desc nulls last, a.id desc limit 1) n on true"
            + " where j.status = 'open'";
    String update =
        "update job_score set scorer_version = ?, rule_score = ?, office_role = ?,"
            + " technical = ?, manual = ?, junior = ?, tier = ?, scored_at = now() where job_id = ?";
    int n = 0;
    boolean auto = c.getAutoCommit();
    c.setAutoCommit(false);
    try (Statement st = c.createStatement();
        PreparedStatement up = c.prepareStatement(update)) {
      st.setFetchSize(2000);
      try (ResultSet rs = st.executeQuery(select)) {
        while (rs.next()) {
          var r = scorer.score(rs.getString(2), rs.getString(3), rs.getString(4));
          boolean lang = rs.getBoolean(5);
          up.setInt(1, RuleScorer.VERSION);
          up.setInt(2, r.ruleScore());
          up.setBoolean(3, r.officeRole());
          up.setBoolean(4, r.technical());
          up.setBoolean(5, r.manual());
          up.setBoolean(6, r.junior());
          up.setInt(7, r.tier(lang));
          up.setLong(8, rs.getLong(1));
          up.addBatch();
          n++;
          if (n % BATCH == 0) {
            up.executeBatch();
          }
        }
      }
      up.executeBatch();
    } finally {
      c.setAutoCommit(auto);
    }
    LOG.info("scored {} open jobs (scorer version {})", n, RuleScorer.VERSION);
    return n;
  }
}
