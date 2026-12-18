package cz.jobsearcher.store;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The upload/download bundle: a zip with exactly the files {@link DataExporter} reads, at the same
 * relative paths as in the data directory. Nothing else is ever written into or accepted from a
 * bundle (never the RES CSV, domain lists, registers, logs or config).
 *
 * <p>Layout (the allow-list is {@link #isAllowedPath}):
 *
 * <pre>
 * companies/companies.jsonl
 * ares-cache/&lt;ico&gt;.json | &lt;ico&gt;.404
 * validation/{results.jsonl,run.json,sample.csv,truth-*.csv,report-*.md}
 * validation/&lt;label&gt;/{results.jsonl,run.json}
 * validation/&lt;set&gt;/{sample.csv,truth-*.csv,report-*.md}
 * validation/&lt;set&gt;/&lt;label&gt;/{results.jsonl,run.json}
 * phase2/aggregator-search/&lt;n&gt;.json
 * phase2/job-sources.csv
 * match-cache*&#47;results/&lt;ico&gt;.json
 * match-cache*&#47;search/&lt;provider&gt;/&lt;hash&gt;.json
 * </pre>
 */
public final class DataBundle {
  private static final Logger LOG = LoggerFactory.getLogger(DataBundle.class);

  private static final String SEG = "[A-Za-z0-9][A-Za-z0-9_.\\-]{0,99}";
  private static final String ID = "[A-Za-z0-9_\\-]{1,128}";
  private static final List<Pattern> ALLOWED =
      List.of(
          Pattern.compile("companies/companies\\.jsonl"),
          Pattern.compile("ares-cache/[A-Za-z0-9_\\-]{1,64}\\.(json|404)"),
          Pattern.compile("validation/(results\\.jsonl|run\\.json|sample\\.csv)"),
          Pattern.compile("validation/truth-" + SEG + "\\.csv"),
          Pattern.compile("validation/report-" + SEG + "\\.md"),
          Pattern.compile("validation/" + SEG + "/(results\\.jsonl|run\\.json)"),
          // sample sets (validation/fresh/...): sample, truth, reports and the runs one level down
          Pattern.compile("validation/" + SEG + "/sample\\.csv"),
          Pattern.compile("validation/" + SEG + "/truth-" + SEG + "\\.csv"),
          Pattern.compile("validation/" + SEG + "/report-" + SEG + "\\.md"),
          Pattern.compile("validation/" + SEG + "/" + SEG + "/(results\\.jsonl|run\\.json)"),
          Pattern.compile("phase2/aggregator-search/[0-9]{1,4}\\.json"),
          Pattern.compile("phase2/job-sources\\.csv"),
          Pattern.compile("match-cache[A-Za-z0-9_\\-]{0,60}/results/" + ID + "\\.json"),
          Pattern.compile(
              "match-cache[A-Za-z0-9_\\-]{0,60}/search/[A-Za-z0-9_\\-]{1,40}/" + ID + "\\.json"));

  private DataBundle() {}

  /**
   * Caps applied while extracting. Sizes are counted on the bytes actually read, never on the sizes
   * the zip declares.
   */
  public record Limits(int maxEntries, long maxEntryBytes, long maxTotalBytes) {
    public static final Limits DEFAULT = new Limits(100_000, 256L << 20, 512L << 20);

    public Limits {
      if (maxEntries < 1 || maxEntryBytes < 1 || maxTotalBytes < 1) {
        throw new IllegalArgumentException("limits must be positive");
      }
    }
  }

  /** Entries and uncompressed bytes of a written or extracted bundle. */
  public record Summary(int entries, long bytes) {}

  /** True when {@code name} is a relative path of the bundle layout (see the class comment). */
  public static boolean isAllowedPath(String name) {
    if (name == null
        || name.isEmpty()
        || name.length() > 400
        || name.contains("..")
        || name.contains("\\")
        || name.startsWith("/")
        || name.indexOf('\0') >= 0) {
      return false;
    }
    for (Pattern p : ALLOWED) {
      if (p.matcher(name).matches()) {
        return true;
      }
    }
    return false;
  }

  // ---------------------------------------------------------------- write

  /** Zips the files of {@code dataDir} that the exporter reads. The stream is not closed. */
  public static Summary write(Path dataDir, OutputStream out) {
    var files = new ArrayList<String>();
    collect(files, dataDir, DataFiles.companiesFile(dataDir));
    DataFiles.list(dataDir.resolve("ares-cache"), "*.json")
        .forEach(p -> collect(files, dataDir, p));
    DataFiles.list(dataDir.resolve("ares-cache"), "*.404").forEach(p -> collect(files, dataDir, p));
    for (var run : DataFiles.runs(dataDir)) {
      if (run.runJson() != null) {
        collect(files, dataDir, run.runJson());
      }
      if ("latest-cache".equals(run.kind())) {
        DataFiles.list(run.source(), "*.json").forEach(p -> collect(files, dataDir, p));
      } else {
        collect(files, dataDir, run.source());
      }
    }
    DataFiles.searchFiles(dataDir).forEach(f -> collect(files, dataDir, f.path()));
    for (var set : DataFiles.sampleSets(dataDir)) {
      collect(files, dataDir, set.dir().resolve("sample.csv"));
      DataFiles.list(set.dir(), "truth-*.csv").forEach(p -> collect(files, dataDir, p));
    }
    DataFiles.reportFiles(dataDir).values().forEach(p -> collect(files, dataDir, p));
    collect(files, dataDir, DataFiles.jobSourcesFile(dataDir));

    var seen = new HashSet<String>();
    int entries = 0;
    long bytes = 0;
    try {
      var zip = new ZipOutputStream(out);
      for (String name : files) {
        if (!seen.add(name)) {
          continue;
        }
        Path p = dataDir.resolve(name);
        var e = new ZipEntry(name);
        e.setLastModifiedTime(FileTime.from(DataFiles.mtime(p)));
        zip.putNextEntry(e);
        bytes += Files.copy(p, zip);
        zip.closeEntry();
        entries++;
      }
      zip.finish();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return new Summary(entries, bytes);
  }

  private static void collect(List<String> names, Path dataDir, Path file) {
    if (file == null || !Files.isRegularFile(file)) {
      return;
    }
    String name = dataDir.relativize(file).toString().replace('\\', '/');
    if (isAllowedPath(name)) {
      names.add(name);
    } else {
      LOG.warn("not bundled (name not in the bundle layout): {}", name);
    }
  }

  // ---------------------------------------------------------------- extract

  /**
   * Extracts a bundle into {@code dir} (which must exist; existing files are never overwritten).
   * Refuses: names outside the allow-list (so no absolute paths, {@code ..}, backslashes or other
   * layouts), duplicate entries, more entries or bytes than {@code limits}, and anything that would
   * end up outside {@code dir}. The stream is not closed.
   *
   * @throws BundleException the bundle is refused; files already written stay in {@code dir}, the
   *     caller deletes it
   */
  public static Summary extract(InputStream in, Path dir, Limits limits) {
    Path root = dir.toAbsolutePath().normalize();
    var names = new HashSet<String>();
    int entries = 0;
    long total = 0;
    try {
      var zip = new ZipInputStream(in);
      ZipEntry e;
      while ((e = zip.getNextEntry()) != null) {
        String name = e.getName();
        if (e.isDirectory()) {
          if (name.contains("..") || name.startsWith("/") || name.contains("\\")) {
            throw invalid("illegal entry name");
          }
          continue;
        }
        if (!isAllowedPath(name)) {
          throw invalid("entry not allowed in a bundle: " + printable(name));
        }
        if (!names.add(name)) {
          throw invalid("duplicate entry: " + name);
        }
        if (++entries > limits.maxEntries()) {
          throw tooLarge("more than " + limits.maxEntries() + " entries");
        }
        Path target = root.resolve(name).normalize();
        if (!target.startsWith(root) || target.equals(root)) {
          throw invalid("entry outside the target directory: " + printable(name));
        }
        Files.createDirectories(target.getParent());
        long size = 0;
        try (var os = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW)) {
          byte[] buf = new byte[64 * 1024];
          int n;
          while ((n = zip.read(buf)) > 0) {
            size += n;
            total += n;
            if (size > limits.maxEntryBytes()) {
              throw tooLarge("entry " + name + " larger than " + limits.maxEntryBytes() + " bytes");
            }
            if (total > limits.maxTotalBytes()) {
              throw tooLarge("uncompressed size over " + limits.maxTotalBytes() + " bytes");
            }
            os.write(buf, 0, n);
          }
        }
        if (e.getLastModifiedTime() != null) {
          Files.setLastModifiedTime(target, e.getLastModifiedTime());
        }
      }
    } catch (ZipException e) {
      throw new BundleException(
          BundleException.Reason.INVALID, "not a valid zip: " + e.getMessage(), e);
    } catch (FileAlreadyExistsException | NoSuchFileException e) {
      throw new BundleException(BundleException.Reason.INVALID, "conflicting entry paths", e);
    } catch (FileSystemException e) {
      if (e.getReason() != null && e.getReason().toLowerCase().contains("not a directory")) {
        throw new BundleException(BundleException.Reason.INVALID, "conflicting entry paths", e);
      }
      throw new UncheckedIOException(e);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    if (entries == 0) {
      throw invalid("the bundle has no files");
    }
    return new Summary(entries, total);
  }

  /** Names of the files that exist under {@code dir}, relative with '/', sorted. */
  public static Set<String> listFiles(Path dir) {
    try (var s = Files.walk(dir)) {
      var out = new java.util.TreeSet<String>();
      s.filter(Files::isRegularFile)
          .forEach(p -> out.add(dir.relativize(p).toString().replace('\\', '/')));
      return out;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static BundleException invalid(String m) {
    return new BundleException(BundleException.Reason.INVALID, m);
  }

  private static BundleException tooLarge(String m) {
    return new BundleException(BundleException.Reason.TOO_LARGE, m);
  }

  private static String printable(String s) {
    String t = s.length() > 120 ? s.substring(0, 120) + "..." : s;
    return t.replaceAll("[^\\x20-\\x7E]", "?");
  }
}
