package cz.jobsearcher.app.geo;

import cz.jobsearcher.app.imports.ImportProperties;
import java.io.IOException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Fills {@code geo_point} for the open jobs: the municipality points first (few, and the fallback
 * of every job), then the address points. Polite: batches, a pause between requests, a request cap
 * per run; a failed lookup is stored with null coordinates and repeated only after {@code
 * retryAfter}. A transport error ends the run without storing anything for the batch at hand.
 */
@Service
public class GeoService {
  private static final Logger log = LoggerFactory.getLogger(GeoService.class);

  /** What a run did. */
  public record Result(int requests, int found, int notFound, boolean aborted) {}

  public enum Status {
    STARTED,
    ALREADY_RUNNING,
    DISABLED
  }

  private final JdbcClient jdbc;
  private final RuianClient client;
  private final GeoProperties props;
  private final ImportProperties importProps;
  private final Clock clock;
  private final AtomicBoolean running = new AtomicBoolean();

  public GeoService(
      JdbcClient jdbc,
      RuianClient client,
      GeoProperties props,
      ImportProperties importProps,
      Clock clock) {
    this.jdbc = jdbc;
    this.client = client;
    this.props = props;
    this.importProps = importProps;
    this.clock = clock;
  }

  /** Same switch as the import: JOBSEARCHER_IMPORT_ENABLED. */
  public boolean enabled() {
    return importProps.enabled();
  }

  public boolean isRunning() {
    return running.get();
  }

  /** Starts a run in the background (the admin button). */
  public Status startManual() {
    if (!enabled()) {
      return Status.DISABLED;
    }
    if (!running.compareAndSet(false, true)) {
      return Status.ALREADY_RUNNING;
    }
    Thread.ofVirtual()
        .name("geocoder")
        .start(() -> {
          try {
            runLocked();
          } finally {
            running.set(false);
          }
        });
    return Status.STARTED;
  }

  /** One run, in the calling thread; null when another run is in progress. */
  public Result run() {
    if (!running.compareAndSet(false, true)) {
      return null;
    }
    try {
      return runLocked();
    } finally {
      running.set(false);
    }
  }

  private Result runLocked() {
    int requests = 0;
    int found = 0;
    int notFound = 0;
    boolean aborted = false;
    try {
      for (String kind : List.of("municipality", "address")) {
        boolean address = kind.equals("address");
        int batch = address ? props.addressBatch() : props.municipalityBatch();
        List<String> codes = missing(kind);
        for (int i = 0; i < codes.size(); i += batch) {
          if (requests >= props.maxRequests()) {
            log.info("Geocoder: request cap of {} reached", props.maxRequests());
            return new Result(requests, found, notFound, false);
          }
          if (requests > 0) {
            Thread.sleep(props.minInterval());
          }
          List<String> part = codes.subList(i, Math.min(codes.size(), i + batch));
          requests++;
          Map<String, double[]> points =
              address ? client.addresses(part) : client.municipalities(part);
          for (String code : part) {
            double[] p = points.get(code);
            store(kind, code, p);
            if (p == null) {
              notFound++;
            } else {
              found++;
            }
          }
        }
      }
    } catch (IOException | RuntimeException e) {
      log.warn("Geocoder stopped: {}", e.toString());
      aborted = true;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      aborted = true;
    }
    log.info(
        "Geocoder: {} requests, {} points found, {} not found{}",
        requests,
        found,
        notFound,
        aborted ? ", stopped early" : "");
    return new Result(requests, found, notFound, aborted);
  }

  /**
   * Codes of open in-area locations without a point, or whose failed lookup is older than the retry
   * period. Codes the service cannot be asked about are stored as failed right away.
   */
  List<String> missing(String kind) {
    String column = kind.equals("address") ? "l.ruian_address_code" : "trim(l.municipality_code)";
    Timestamp cutoff = Timestamp.from(clock.instant().minus(props.retryAfter()));
    List<String> all =
        jdbc.sql(
                "select distinct "
                    + column
                    + " from job_ad_location l join job_ad a on a.id = l.ad_id"
                    + " where a.closed_at is null and l.in_area and "
                    + column
                    + " is not null and not exists (select 1 from geo_point g where g.kind = ?"
                    + " and g.code = "
                    + column
                    + " and (g.lat is not null or g.fetched_at > ?)) order by 1")
            .param(kind)
            .param(cutoff)
            .query(String.class)
            .list();
    List<String> valid = new ArrayList<>();
    for (String code : all) {
      if (RuianClient.validCode(code)) {
        valid.add(code);
      } else {
        store(kind, code, null);
      }
    }
    return valid;
  }

  private void store(String kind, String code, double[] point) {
    jdbc.sql(
            "insert into geo_point (kind, code, lat, lon, fetched_at) values (?, ?, ?, ?, ?)"
                + " on conflict (kind, code) do update set lat = excluded.lat, lon = excluded.lon,"
                + " fetched_at = excluded.fetched_at")
        .param(kind)
        .param(code)
        .param(point == null ? null : Double.valueOf(point[0]))
        .param(point == null ? null : Double.valueOf(point[1]))
        .param(Timestamp.from(clock.instant()))
        .update();
  }
}
