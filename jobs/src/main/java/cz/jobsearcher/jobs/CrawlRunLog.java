package cz.jobsearcher.jobs;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import javax.sql.DataSource;

/** The {@code crawl_run} rows of one source, as the nightly import writes them. */
public final class CrawlRunLog {
  private static final String MPSV = "mpsv";

  private final DataSource ds;
  private final String source;

  /** The log of the MPSV source. */
  public CrawlRunLog(DataSource ds) {
    this(ds, MPSV);
  }

  public CrawlRunLog(DataSource ds, String source) {
    this.ds = ds;
    this.source = source;
  }

  /**
   * Opens a run. Rows still marked running belong to a run that died with its process (the caller
   * holds the import lock, so none can be live) and are closed as failed.
   */
  public long start(String triggeredBy) throws SQLException {
    try (Connection c = ds.getConnection()) {
      try (PreparedStatement ps =
          c.prepareStatement(
              "update crawl_run set status = 'failed', finished_at = now(),"
                  + " error = 'interrupted: the process ended before the run finished'"
                  + " where source_code = ? and status = 'running'")) {
        ps.setString(1, source);
        ps.executeUpdate();
      }
      try (PreparedStatement ps =
          c.prepareStatement(
              "insert into crawl_run (source_code, triggered_by) values (?, ?) returning id")) {
        ps.setString(1, source);
        ps.setString(2, triggeredBy);
        try (ResultSet rs = ps.executeQuery()) {
          rs.next();
          return rs.getLong(1);
        }
      }
    }
  }

  /**
   * Closes a run. Counters of a load (seen, new, ...) are written by the loader; they stay as they
   * are. The MPSV and ARES request counts, validators and the final status and error go here.
   *
   * @param stats the load's stats, null when nothing was loaded
   */
  public void finish(
      long runId,
      String status,
      String error,
      boolean unchanged,
      String etag,
      Instant lastModified,
      int mpsvRequests,
      LoadStats stats)
      throws SQLException {
    try (Connection c = ds.getConnection();
        PreparedStatement ps =
            c.prepareStatement(
                "update crawl_run set finished_at = now(), status = ?, error = ?, unchanged = ?,"
                    + " etag = ?, source_last_modified = ?, http_requests = ?, ares_lookups = ?,"
                    + " ares_requests = ?, ares_errors = ? where id = ?")) {
      ps.setString(1, status);
      ps.setString(2, error == null ? null : error.substring(0, Math.min(error.length(), 2000)));
      ps.setBoolean(3, unchanged);
      ps.setString(4, etag);
      ps.setTimestamp(5, lastModified == null ? null : Timestamp.from(lastModified));
      ps.setInt(6, mpsvRequests);
      ps.setObject(7, stats == null ? null : (int) stats.aresLookups);
      ps.setObject(8, stats == null ? null : (int) stats.aresRequests);
      ps.setObject(9, stats == null ? null : (int) stats.aresErrors);
      ps.setLong(10, runId);
      ps.executeUpdate();
    }
  }

  /**
   * Closes the run of a board: status, error, the counters of the load, the requests made and
   * whether the run was a complete sweep.
   */
  public void finishBoard(
      long runId, String status, String error, int requests, boolean complete, LoadStats stats)
      throws SQLException {
    try (Connection c = ds.getConnection();
        PreparedStatement ps =
            c.prepareStatement(
                "update crawl_run set finished_at = now(), status = ?, error = ?,"
                    + " http_requests = ?, complete = ?, ads_seen = ?, ads_new = ?,"
                    + " ads_changed = ?, ads_closed = ?, ares_lookups = ?, ares_requests = ?,"
                    + " ares_errors = ? where id = ?")) {
      ps.setString(1, status);
      ps.setString(2, error == null ? null : error.substring(0, Math.min(error.length(), 2000)));
      ps.setInt(3, requests);
      ps.setBoolean(4, complete);
      ps.setObject(5, stats == null ? null : (int) stats.adsSeen);
      ps.setObject(6, stats == null ? null : (int) stats.adsNew);
      ps.setObject(7, stats == null ? null : (int) stats.adsChanged);
      ps.setObject(8, stats == null ? null : (int) stats.adsClosed);
      ps.setObject(9, stats == null ? null : (int) stats.aresLookups);
      ps.setObject(10, stats == null ? null : (int) stats.aresRequests);
      ps.setObject(11, stats == null ? null : (int) stats.aresErrors);
      ps.setLong(12, runId);
      ps.executeUpdate();
    }
  }

  /** ETag and Last-Modified of the newest run that finished ok; both null when there is none. */
  public MpsvDownloader.Validators lastValidators() throws SQLException {
    try (Connection c = ds.getConnection();
        PreparedStatement ps =
            c.prepareStatement(
                "select etag, source_last_modified from crawl_run where source_code = ?"
                    + " and status = 'ok' and (etag is not null or source_last_modified is not null)"
                    + " order by started_at desc, id desc limit 1")) {
      ps.setString(1, source);
      try (ResultSet rs = ps.executeQuery()) {
        if (!rs.next()) {
          return MpsvDownloader.Validators.NONE;
        }
        Timestamp t = rs.getTimestamp(2);
        return new MpsvDownloader.Validators(rs.getString(1), t == null ? null : t.toInstant());
      }
    }
  }
}
