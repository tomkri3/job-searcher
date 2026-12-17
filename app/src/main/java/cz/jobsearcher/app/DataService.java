package cz.jobsearcher.app;

import cz.jobsearcher.store.BundleWriter;
import cz.jobsearcher.store.DataBundle;
import cz.jobsearcher.store.DataExporter;
import cz.jobsearcher.store.DataSummary;
import cz.jobsearcher.store.VerifyReport;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class DataService {
  private static final Logger LOG = LoggerFactory.getLogger(DataService.class);
  private static final int MAX_MISMATCHES = 200;

  /** What an upload returns. */
  public record UploadResult(Map<String, Long> exported, Verify verify) {
    public boolean ok() {
      return verify.ok();
    }
  }

  public record Verify(
      boolean ok,
      Map<String, Long> fileCounts,
      Map<String, Long> dbCounts,
      int mismatchTotal,
      List<String> mismatches) {}

  /** Another upload is running. */
  public static final class BusyException extends RuntimeException {
    BusyException() {
      super("another upload is in progress");
    }
  }

  private final DataSource ds;
  private final DataBundle.Limits limits;
  private final Semaphore uploads = new Semaphore(1);

  public DataService(DataSource ds, AppProperties props) {
    this.ds = ds;
    var u = props.upload();
    this.limits = new DataBundle.Limits(u.maxEntries(), u.maxEntryBytes(), u.maxTotalBytes());
  }

  public Map<String, Long> summary() {
    return DataSummary.counts(ds);
  }

  /** Validates and extracts the bundle into a temp dir, exports it, verifies, deletes the dir. */
  public UploadResult upload(InputStream bundle) {
    if (!uploads.tryAcquire()) {
      throw new BusyException();
    }
    Path tmp = null;
    try {
      tmp = Files.createTempDirectory("jobsearcher-upload-");
      var s = DataBundle.extract(bundle, tmp, limits);
      LOG.info("upload: {} files, {} bytes", s.entries(), s.bytes());
      var report = DataExporter.exportAll(tmp, ds);
      VerifyReport v = DataExporter.verify(tmp, ds);
      var all = v.mismatches();
      return new UploadResult(
          report.rows(),
          new Verify(
              v.ok(),
              v.fileCounts(),
              v.dbCounts(),
              all.size(),
              all.subList(0, Math.min(all.size(), MAX_MISMATCHES))));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } finally {
      if (tmp != null) {
        deleteQuietly(tmp);
      }
      uploads.release();
    }
  }

  public void download(OutputStream out) {
    var s = BundleWriter.write(ds, out);
    LOG.info("download: {} files, {} bytes", s.entries(), s.bytes());
  }

  static void deleteQuietly(Path dir) {
    try {
      Files.walkFileTree(
          dir,
          new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
              Files.delete(f);
              return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path d, IOException e) throws IOException {
              Files.delete(d);
              return FileVisitResult.CONTINUE;
            }
          });
    } catch (IOException e) {
      LOG.warn("could not delete {}: {}", dir, e.toString());
    }
  }
}
