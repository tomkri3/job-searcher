package cz.jobsearcher.app.imports;

import cz.jobsearcher.boards.BoardReader;
import cz.jobsearcher.companies.AresClient;
import cz.jobsearcher.jobs.Area;
import cz.jobsearcher.jobs.AresEmployerResolver;
import cz.jobsearcher.jobs.CrawlRunLog;
import cz.jobsearcher.jobs.JobModelLoader;
import cz.jobsearcher.jobs.LanguageMatch;
import cz.jobsearcher.jobs.LoadStats;
import cz.jobsearcher.jobs.MpsvDownloader;
import cz.jobsearcher.jobs.ScoringConfig;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * One import run: conditional download of the MPSV file; on 304 only a {@code crawl_run}, on 200 an
 * area-scope load (unknown employers through ARES) and the scorer. Single-flight across threads and
 * processes: a Postgres advisory lock held on its own connection for the whole run.
 */
@Service
public class ImportService {
  private static final Logger LOG = LoggerFactory.getLogger(ImportService.class);

  /** Key of the advisory lock (any constant; "job-searcher import"). */
  static final long LOCK_KEY = 0x4A53_494D_5052_5400L;

  public enum Status {
    /** A manual run was started in the background. */
    STARTED,
    /** JOBSEARCHER_IMPORT_ENABLED is not true; nothing was done. */
    DISABLED,
    /** No usable private config; nothing was done. */
    NOT_CONFIGURED,
    /** Another run holds the lock; nothing was done. */
    ALREADY_RUNNING,
    /** The server answered 304; a crawl_run was recorded. */
    UNCHANGED,
    /** The file was loaded and scored. */
    LOADED,
    /** The run failed; a crawl_run with the error was recorded. */
    FAILED
  }

  /** What a call did; runId is null when no crawl_run was written. */
  public record Outcome(Status status, String message, Long runId) {}

  private final DataSource ds;
  private final ImportProperties props;
  private final Clock clock;
  private final CrawlRunLog runs;
  private final AtomicBoolean running = new AtomicBoolean();

  private final Map<String, BoardReader> readers = new LinkedHashMap<>();

  /** Without board readers: only the MPSV import. */
  public ImportService(DataSource ds, ImportProperties props, Clock clock) {
    this(ds, props, clock, List.of());
  }

  @Autowired
  public ImportService(
      DataSource ds, ImportProperties props, Clock clock, List<BoardReader> boardReaders) {
    this.ds = ds;
    this.props = props;
    this.clock = clock;
    this.runs = new CrawlRunLog(ds);
    boardReaders.forEach(r -> readers.put(r.sourceCode(), r));
  }

  public boolean enabled() {
    return props.enabled();
  }

  /** The reason the import cannot start, or null: it is disabled or its private config is bad. */
  public Outcome refusal() {
    if (!props.enabled()) {
      return new Outcome(
          Status.DISABLED, "the import is disabled (JOBSEARCHER_IMPORT_ENABLED is not true)", null);
    }
    Path cfg = props.privateConfigPath();
    if (cfg == null) {
      String m =
          "JOBSEARCHER_PRIVATE_CONFIG is not set: the import refuses to run (it needs the private"
              + " properties file with the area and scoring settings)";
      LOG.error(m);
      return new Outcome(Status.NOT_CONFIGURED, m, null);
    }
    if (!Files.isRegularFile(cfg) || !Files.isReadable(cfg)) {
      String m = "the private config " + cfg + " is not a readable file: the import refuses to run";
      LOG.error(m);
      return new Outcome(Status.NOT_CONFIGURED, m, null);
    }
    return null;
  }

  /** True while a run of this process is in progress (the lock also covers other processes). */
  public boolean isRunning() {
    return running.get();
  }

  /**
   * Starts a manual run in the background (the admin button). The refusal reasons are returned at
   * once; the result of the run itself shows in the crawl_run table.
   */
  public Outcome startManual() {
    Outcome refused = refusal();
    if (refused != null) {
      return refused;
    }
    if (running.get()) {
      return new Outcome(Status.ALREADY_RUNNING, "an import is already running", null);
    }
    Thread.ofVirtual().name("import-manual").start(() -> run("manual"));
    return new Outcome(Status.STARTED, "import started", null);
  }

  /**
   * Runs the import on the calling thread. Never throws: every outcome is returned and, once a run
   * was opened, recorded in {@code crawl_run}.
   *
   * @param trigger "schedule" or "manual"
   */
  public Outcome run(String trigger) {
    Outcome refused = refusal();
    if (refused != null) {
      return refused;
    }
    if (!running.compareAndSet(false, true)) {
      return new Outcome(Status.ALREADY_RUNNING, "an import is already running", null);
    }
    try (Connection lock = ds.getConnection()) {
      if (!tryLock(lock)) {
        LOG.info("import skipped: another run holds the lock");
        return new Outcome(Status.ALREADY_RUNNING, "an import is already running", null);
      }
      try {
        return runLocked(props.privateConfigPath(), trigger);
      } finally {
        unlock(lock);
      }
    } catch (SQLException e) {
      LOG.error("import could not take the lock", e);
      return new Outcome(Status.FAILED, "database error: " + e.getMessage(), null);
    } finally {
      running.set(false);
    }
  }

  /** The MPSV step, then every enabled board, then the scorer once. */
  private Outcome runLocked(Path cfg, String trigger) throws SQLException {
    Outcome mpsv = runMpsv(cfg, trigger);
    boolean boardsChanged = false;
    try {
      boardsChanged = new BoardRuns(ds, props, clock, readers).runAll(cfg, trigger);
    } catch (RuntimeException | Error e) {
      LOG.error("the board runs failed", e);
    }
    if (mpsv.status() == Status.LOADED || boardsChanged) {
      try {
        new JobModelLoader(ds, new Area(Set.of()), LanguageMatch.load(cfg), ScoringConfig.load(cfg))
            .scoreOpenJobs();
      } catch (SQLException | RuntimeException e) {
        LOG.error("scoring failed", e);
      }
    }
    return mpsv;
  }

  private Outcome runMpsv(Path cfg, String trigger) throws SQLException {
    long runId = runs.start(trigger);
    int requests = 0;
    Path file = null;
    try {
      var previous = runs.lastValidators();
      Path tmp = props.tempDirPath();
      file =
          tmp == null
              ? Files.createTempFile("mpsv-", ".json")
              : Files.createTempFile(tmp, "mpsv-", ".json");
      var downloader =
          new MpsvDownloader(
              props.mpsvUrl(),
              props.connectTimeout(),
              props.readTimeout(),
              props.retryDelay(),
              props.maxBytes());
      LOG.info(
          "import {} started (run {}), conditional GET with etag {}",
          trigger,
          runId,
          previous.etag());
      var result = downloader.download(previous, file);
      requests = result.requests();
      if (result.notModified()) {
        var modified =
            result.lastModified() != null ? result.lastModified() : previous.lastModified();
        runs.finish(runId, "ok", null, true, result.etag(), modified, requests, null);
        LOG.info("import run {}: 304 Not Modified, nothing to do", runId);
        return new Outcome(Status.UNCHANGED, "MPSV file unchanged (304)", runId);
      }
      LOG.info("downloaded {} bytes; loading", result.bytes());

      Area area = Area.fromDatabase(ds, cfg);
      if (area.municipalityCodes().isEmpty()) {
        throw new IllegalStateException(
            "the area is empty: no area_list companies with a municipality code in the database"
                + " and no area.municipalityCodes in the private config");
      }
      var language = LanguageMatch.load(cfg);
      var scoring = ScoringConfig.load(cfg);
      var ares =
          new AresClient(
              props.aresBaseUrl(), null, props.aresMinInterval(), 3, Duration.ofSeconds(2));
      var resolver =
          new AresEmployerResolver(
              ds, ares, props.aresMaxLookups(), props.aresNotFoundRecheck(), clock);
      LoadStats stats =
          new JobModelLoader(ds, area, language, scoring)
              .scope(JobModelLoader.Scope.AREA)
              .scoreAfterLoad(false)
              .employerResolver(resolver)
              .loadInto(file, result.lastModified(), runId);
      runs.finish(runId, "ok", null, false, result.etag(), result.lastModified(), requests, stats);
      String summary =
          "seen %d, new %d, changed %d, closed %d, ARES lookups %d (errors %d)"
              .formatted(
                  stats.adsSeen,
                  stats.adsNew,
                  stats.adsChanged,
                  stats.adsClosed,
                  stats.aresLookups,
                  stats.aresErrors);
      LOG.info("import run {} done: {}", runId, summary);
      return new Outcome(Status.LOADED, summary, runId);
    } catch (MpsvDownloader.DownloadException e) {
      return fail(runId, e.requests(), e.getMessage(), e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return fail(runId, requests, "interrupted", e);
    } catch (Exception | Error e) {
      return fail(runId, requests, e.toString(), e);
    } finally {
      if (file != null) {
        try {
          Files.deleteIfExists(file);
        } catch (IOException e) {
          LOG.warn("cannot delete {}: {}", file, e.toString());
        }
      }
    }
  }

  private Outcome fail(long runId, int requests, String message, Throwable cause) {
    LOG.error("import run {} failed: {}", runId, message, cause);
    try {
      runs.finish(runId, "failed", message, false, null, null, requests, null);
    } catch (SQLException e) {
      LOG.error("cannot record the failure of run {}", runId, e);
    }
    return new Outcome(Status.FAILED, message, runId);
  }

  private static boolean tryLock(Connection c) throws SQLException {
    try (PreparedStatement ps = c.prepareStatement("select pg_try_advisory_lock(?)")) {
      ps.setLong(1, LOCK_KEY);
      try (ResultSet rs = ps.executeQuery()) {
        return rs.next() && rs.getBoolean(1);
      }
    }
  }

  private static void unlock(Connection c) {
    try (PreparedStatement ps = c.prepareStatement("select pg_advisory_unlock(?)")) {
      ps.setLong(1, LOCK_KEY);
      ps.execute();
    } catch (SQLException e) {
      LOG.warn("cannot release the import lock: {}", e.toString());
    }
  }
}
