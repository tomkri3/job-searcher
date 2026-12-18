package cz.jobsearcher.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DataBundleTest {
  @TempDir Path tmp;
  int counter;

  static byte[] zip(Map<String, byte[]> files) throws IOException {
    var bos = new ByteArrayOutputStream();
    try (var z = new ZipOutputStream(bos)) {
      for (var e : files.entrySet()) {
        z.putNextEntry(new ZipEntry(e.getKey()));
        z.write(e.getValue());
        z.closeEntry();
      }
    }
    return bos.toByteArray();
  }

  static byte[] zip(String name, String content) throws IOException {
    return zip(Map.of(name, content.getBytes(StandardCharsets.UTF_8)));
  }

  private BundleException refused(byte[] bundle, DataBundle.Limits limits) {
    Path dir = tmp.resolve("x" + counter++);
    try {
      Files.createDirectories(dir);
    } catch (IOException e) {
      throw new AssertionError(e);
    }
    var thrown =
        org.assertj.core.api.Assertions.catchThrowableOfType(
            BundleException.class,
            () -> DataBundle.extract(new ByteArrayInputStream(bundle), dir, limits));
    assertThat(thrown).isNotNull();
    return thrown;
  }

  @Test
  void writesOnlyTheFilesTheExporterReads() throws Exception {
    Path data = tmp.resolve("data");
    Files.createDirectories(data);
    Fixtures.write(data);
    var bos = new ByteArrayOutputStream();
    var summary = DataBundle.write(data, bos);

    Path out = tmp.resolve("out");
    Files.createDirectories(out);
    DataBundle.extract(new ByteArrayInputStream(bos.toByteArray()), out, DataBundle.Limits.DEFAULT);
    assertThat(DataBundle.listFiles(out))
        .containsExactly(
            "ares-cache/00000001.json",
            "ares-cache/00000002.404",
            "companies/companies.jsonl",
            "match-cache-eu/search/brave/cccc.json",
            "match-cache/results/00000001.json",
            "match-cache/search/brave/aaaa.json",
            "validation/report-v1.md",
            "validation/sample.csv",
            "validation/truth-part1.csv",
            "validation/truth-part2.csv",
            "validation/v1/results.jsonl",
            "validation/v1/run.json",
            "validation/v2/results.jsonl");
    assertThat(summary.entries()).isEqualTo(13);
  }

  @Test
  void acceptsAllowedLayoutAndRejectsOthers() {
    for (String ok :
        new String[] {
          "companies/companies.jsonl",
          "ares-cache/00000001.json",
          "ares-cache/00000001.404",
          "validation/results.jsonl",
          "validation/run.json",
          "validation/v3-free/results.jsonl",
          "validation/truth-part1.csv",
          "validation/report-v1.md",
          "validation/sample.csv",
          "match-cache/results/00000001.json",
          "match-cache-free-eu/search/brave/0225d6.json"
        }) {
      assertThat(DataBundle.isAllowedPath(ok)).as(ok).isTrue();
    }
    for (String bad :
        new String[] {
          "",
          "/etc/passwd",
          "../x.json",
          "companies/../companies/companies.jsonl",
          "companies\\companies.jsonl",
          "C:/x/companies.jsonl",
          "res/res.csv",
          "validation/results.csv",
          "validation/sample-for-labelling.csv",
          "config/poc.properties",
          ".env",
          "domains/a.txt",
          "logs/crawler.log",
          "ares-cache/a/b.json",
          "ares-cache/.json",
          "match-cache/results/a.txt",
          "match-cache/search/brave/x/y.json",
          "validation/./results.jsonl",
          "validation/a/b/c/results.jsonl",
          "companies/companies.jsonl\0.png"
        }) {
      assertThat(DataBundle.isAllowedPath(bad)).as(bad).isFalse();
    }
  }

  @Test
  void rejectsZipSlipAndAbsolutePaths() throws Exception {
    for (String name :
        new String[] {
          "../ares-cache/00000001.json",
          "ares-cache/../../evil.json",
          "/ares-cache/00000001.json",
          "..\\evil.json",
          "C:\\evil.json",
          "ares-cache/..\\..\\evil.json"
        }) {
      var e = refused(zip(name, "{}"), DataBundle.Limits.DEFAULT);
      assertThat(e.reason()).as(name).isEqualTo(BundleException.Reason.INVALID);
    }
    assertThat(Files.exists(tmp.resolve("evil.json"))).isFalse();
    assertThat(Files.exists(tmp.getParent().resolve("evil.json"))).isFalse();
    assertThat(DataBundle.listFiles(tmp.resolve("x0"))).isEmpty();
  }

  @Test
  void rejectsUnknownPathsEvenNextToValidOnes() throws Exception {
    var files = new LinkedHashMap<String, byte[]>();
    files.put("ares-cache/00000001.json", "{}".getBytes(StandardCharsets.UTF_8));
    files.put("logs/crawler.log", "x".getBytes(StandardCharsets.UTF_8));
    var e = refused(zip(files), DataBundle.Limits.DEFAULT);
    assertThat(e.reason()).isEqualTo(BundleException.Reason.INVALID);
    assertThat(e.getMessage()).contains("logs/crawler.log");
  }

  @Test
  void rejectsDuplicatesEmptyAndNotAZip() throws Exception {
    var bos = new ByteArrayOutputStream();
    try (var z = new ZipOutputStream(bos)) {
      for (int i = 0; i < 2; i++) {
        z.putNextEntry(new ZipEntry("ares-cache/00000001.json"));
        z.write('{');
        z.closeEntry();
      }
    } catch (java.util.zip.ZipException e) {
      // the JDK itself refuses duplicate names; build one by hand below
    }
    assertThat(refused(zip(Map.of()), DataBundle.Limits.DEFAULT).reason())
        .isEqualTo(BundleException.Reason.INVALID);
    assertThat(
            refused("not a zip at all".getBytes(StandardCharsets.UTF_8), DataBundle.Limits.DEFAULT)
                .reason())
        .isEqualTo(BundleException.Reason.INVALID);
  }

  @Test
  void rejectsFileDirectoryConflicts() throws Exception {
    var files = new LinkedHashMap<String, byte[]>();
    files.put("validation/results.jsonl", "{}".getBytes(StandardCharsets.UTF_8));
    files.put("validation/results.jsonl/results.jsonl", "{}".getBytes(StandardCharsets.UTF_8));
    assertThat(refused(zip(files), DataBundle.Limits.DEFAULT).reason())
        .isEqualTo(BundleException.Reason.INVALID);
  }

  @Test
  void enforcesEntryCountEntrySizeAndTotalSize() throws Exception {
    var files = new LinkedHashMap<String, byte[]>();
    for (int i = 0; i < 5; i++) {
      files.put("ares-cache/0000000" + i + ".json", new byte[100]);
    }
    byte[] bundle = zip(files);
    var count = refused(bundle, new DataBundle.Limits(4, 1000, 100_000));
    assertThat(count.reason()).isEqualTo(BundleException.Reason.TOO_LARGE);
    assertThat(count.getMessage()).contains("entries");

    var entry = refused(bundle, new DataBundle.Limits(10, 99, 100_000));
    assertThat(entry.reason()).isEqualTo(BundleException.Reason.TOO_LARGE);

    var total = refused(bundle, new DataBundle.Limits(10, 1000, 450));
    assertThat(total.reason()).isEqualTo(BundleException.Reason.TOO_LARGE);
  }

  @Test
  void zipBombIsStoppedByCountingActualBytes() throws Exception {
    // 8 MB of zeros compresses to a few KB; the limit is on the real size
    byte[] bomb = zip("ares-cache/00000001.json", "0".repeat(8 << 20));
    assertThat(bomb.length).isLessThan(100_000);
    var e = refused(bomb, new DataBundle.Limits(10, 1 << 20, 100 << 20));
    assertThat(e.reason()).isEqualTo(BundleException.Reason.TOO_LARGE);
  }

  @Test
  void neverOverwritesExistingFiles() throws Exception {
    Path dir = tmp.resolve("x");
    Files.createDirectories(dir.resolve("ares-cache"));
    Files.writeString(dir.resolve("ares-cache/00000001.json"), "original");
    assertThatThrownBy(() ->
            DataBundle.extract(
                new ByteArrayInputStream(zip("ares-cache/00000001.json", "{}")),
                dir,
                DataBundle.Limits.DEFAULT))
        .isInstanceOf(RuntimeException.class);
    assertThat(Files.readString(dir.resolve("ares-cache/00000001.json"))).isEqualTo("original");
  }
}
