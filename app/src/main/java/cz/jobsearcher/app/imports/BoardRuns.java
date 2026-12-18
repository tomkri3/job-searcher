package cz.jobsearcher.app.imports;

import cz.jobsearcher.boards.BoardContext;
import cz.jobsearcher.boards.BoardReadResult;
import cz.jobsearcher.boards.BoardReader;
import cz.jobsearcher.companies.AresClient;
import cz.jobsearcher.jobs.Area;
import cz.jobsearcher.jobs.AresEmployerResolver;
import cz.jobsearcher.jobs.CrawlRunLog;
import cz.jobsearcher.jobs.JobModelLoader;
import cz.jobsearcher.jobs.LanguageMatch;
import cz.jobsearcher.jobs.LoadStats;
import cz.jobsearcher.jobs.ScoringConfig;
import cz.jobsearcher.jobs.boards.BoardSettings;
import cz.jobsearcher.jobs.boards.Localities;
import cz.jobsearcher.jobs.boards.PoliteBoardFetcher;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The board part of an import run: every board named by {@code boards.enabled} of the private
 * config gets its own {@code crawl_run}; a failing board is recorded and the next one still runs.
 * The caller holds the import lock and runs the scorer afterwards.
 */
final class BoardRuns {
  private static final Logger LOG = LoggerFactory.getLogger(BoardRuns.class);

  private final DataSource ds;
  private final ImportProperties props;
  private final Clock clock;
  private final Map<String, BoardReader> readers;

  BoardRuns(DataSource ds, ImportProperties props, Clock clock, Map<String, BoardReader> readers) {
    this.ds = ds;
    this.props = props;
    this.clock = clock;
    this.readers = readers;
  }

  /** Returns true when at least one board run stored something (the scorer must run). */
  boolean runAll(Path cfg, String trigger) throws SQLException {
    List<BoardSettings> enabled;
    try {
      enabled = BoardSettings.load(cfg);
    } catch (RuntimeException e) {
      LOG.error("the board settings of the private config are unusable: {}", e.toString());
      return false;
    }
    if (enabled.isEmpty()) {
      return false;
    }
    Area area = Area.fromDatabase(ds, cfg);
    if (area.municipalityCodes().isEmpty()) {
      LOG.warn("boards are enabled but the area is empty; no board is read");
      return false;
    }
    var ares =
        new AresClient(
            props.aresBaseUrl(), null, props.aresMinInterval(), 3, Duration.ofSeconds(2));
    var resolver =
        new AresEmployerResolver(
            ds, ares, props.aresMaxLookups(), props.aresNotFoundRecheck(), clock);
    var loader =
        new JobModelLoader(ds, area, LanguageMatch.load(cfg), ScoringConfig.empty())
            .scoreAfterLoad(false)
            .employerResolver(resolver);
    var localities = new Localities(area);
    boolean changed = false;
    for (BoardSettings s : enabled) {
      BoardReader reader = readers.get(s.code());
      if (reader == null) {
        LOG.warn("board {} is enabled but no reader is installed for it; skipped", s.code());
        continue;
      }
      if (s.listingUrls().isEmpty()) {
        LOG.warn("board {} has no boards.{}.listingUrls; skipped", s.code(), s.code());
        continue;
      }
      changed |= runBoard(s, reader, loader, localities, trigger);
      if (Thread.currentThread().isInterrupted()) {
        break;
      }
    }
    return changed;
  }

  private boolean runBoard(
      BoardSettings s,
      BoardReader reader,
      JobModelLoader loader,
      Localities localities,
      String trigger)
      throws SQLException {
    var log = new CrawlRunLog(ds, s.code());
    long runId = log.start(trigger);
    int requests = 0;
    try (var fetcher = new PoliteBoardFetcher(s.code(), s.minInterval(), s.maxRequests())) {
      try {
        var ctx =
            new BoardContext(
                fetcher,
                s.listingUrls(),
                s.maxListingPages(),
                s.maxDetails(),
                knownIds(s.code()),
                localities::inArea);
        BoardReadResult result = reader.read(ctx);
        requests = fetcher.requests();
        LoadStats stats = loader.loadBoard(s.code(), result, runId);
        boolean complete = result.completeSweep() && !result.seenIds().isEmpty();
        String note = warnings(result.warnings());
        log.finishBoard(runId, "ok", note, requests, complete, stats);
        LOG.info(
            "board {} run {}: seen {}, new {}, changed {}, closed {}, requests {}, complete {}{}",
            s.code(),
            runId,
            stats.adsSeen,
            stats.adsNew,
            stats.adsChanged,
            stats.adsClosed,
            requests,
            complete,
            note == null ? "" : " (" + note + ")");
        return true;
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return fail(log, runId, fetcher.requests(), "interrupted", e);
      } catch (Exception | Error e) {
        fail(log, runId, fetcher.requests(), e.toString(), e);
        return true; // part of the run may be stored: score
      }
    }
  }

  private static boolean fail(
      CrawlRunLog log, long runId, int requests, String message, Throwable cause) {
    LOG.error("board run {} failed: {}", runId, message, cause);
    try {
      log.finishBoard(runId, "failed", message, requests, false, null);
    } catch (SQLException e) {
      LOG.error("cannot record the failure of board run {}", runId, e);
    }
    return false;
  }

  private static String warnings(List<String> warnings) {
    if (warnings == null || warnings.isEmpty()) {
      return null;
    }
    String head = String.join("; ", warnings.subList(0, Math.min(3, warnings.size())));
    return warnings.size() + " warning(s): " + head;
  }

  private Set<String> knownIds(String code) throws SQLException {
    Set<String> ids = new HashSet<>();
    try (Connection c = ds.getConnection();
        PreparedStatement ps =
            c.prepareStatement("select source_ad_id from job_ad where source_code = ?")) {
      ps.setString(1, code);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          ids.add(rs.getString(1));
        }
      }
    }
    return ids;
  }
}
