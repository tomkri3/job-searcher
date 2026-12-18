package cz.jobsearcher.sources;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Extracts domains of chosen TLDs from a Common Crawl domain-level web graph vertices file. Lines
 * look like {@code id<TAB>cz.example<TAB>numHosts} (reversed domain names, sorted).
 */
public final class CommonCrawlVertices {

  private CommonCrawlVertices() {}

  /** Extracts {@code .cz} domains; reads the whole stream. */
  public static long extractCz(InputStream gzipVertices, Path out) throws IOException {
    return extractCz(gzipVertices, out, false);
  }

  /**
   * As {@link #extractCz(InputStream, Path)}; with {@code stopAfterBlock} reading stops at the
   * first line after the {@code cz.} block (the file is sorted by reversed name).
   */
  public static long extractCz(InputStream gzipVertices, Path out, boolean stopAfterBlock)
      throws IOException {
    return extract(gzipVertices, Map.of("cz", out), stopAfterBlock).get("cz");
  }

  /**
   * Streams gzip-compressed vertices and writes registrable domains (one per line, gzip) of each
   * TLD in {@code outputs} to its path. With {@code stopAfterLastBlock} reading stops at the first
   * line after the block of the alphabetically last TLD. Returns the count written per TLD.
   */
  public static Map<String, Long> extract(
      InputStream gzipVertices, Map<String, Path> outputs, boolean stopAfterLastBlock)
      throws IOException {
    Map<String, Path> sorted = new TreeMap<>(outputs);
    String lastTld = sorted.isEmpty() ? "" : ((TreeMap<String, Path>) sorted).lastKey();
    Map<String, BufferedWriter> writers = new HashMap<>();
    Map<String, Long> counts = new LinkedHashMap<>();
    try {
      for (Map.Entry<String, Path> e : sorted.entrySet()) {
        Path out = e.getValue();
        if (out.getParent() != null) {
          Files.createDirectories(out.getParent());
        }
        OutputStream os = Files.newOutputStream(out);
        writers.put(
            e.getKey(),
            new BufferedWriter(
                new OutputStreamWriter(new GZIPOutputStream(os), StandardCharsets.UTF_8)));
        counts.put(e.getKey(), 0L);
      }
      try (BufferedReader reader =
          new BufferedReader(
              new InputStreamReader(
                  new GZIPInputStream(gzipVertices, 1 << 16), StandardCharsets.UTF_8),
              1 << 16)) {
        String line;
        boolean inLast = false;
        while ((line = reader.readLine()) != null) {
          String rev = reversedName(line);
          if (rev == null) {
            continue;
          }
          int dot = rev.indexOf('.');
          String tld = dot < 0 ? rev : rev.substring(0, dot);
          BufferedWriter w = writers.get(tld);
          if (w != null) {
            String domain = domain(rev, tld);
            if (domain != null) {
              w.write(domain);
              w.newLine();
              counts.merge(tld, 1L, Long::sum);
            }
          }
          boolean last = tld.equals(lastTld);
          if (inLast && !last && stopAfterLastBlock) {
            break;
          }
          inLast |= last;
        }
      }
    } finally {
      IOException failure = null;
      for (BufferedWriter w : writers.values()) {
        try {
          w.close();
        } catch (IOException e) {
          failure = e;
        }
      }
      if (failure != null) {
        throw failure;
      }
    }
    return counts;
  }

  private static String reversedName(String line) {
    int tab1 = line.indexOf('\t');
    if (tab1 < 0) {
      return null;
    }
    int tab2 = line.indexOf('\t', tab1 + 1);
    return (tab2 < 0 ? line.substring(tab1 + 1) : line.substring(tab1 + 1, tab2)).strip();
  }

  private static String domain(String rev, String tld) {
    String label = rev.substring(tld.length() + (rev.length() > tld.length() ? 1 : 0));
    if (rev.length() <= tld.length()
        || label.isEmpty()
        || label.indexOf('.') >= 0
        || label.startsWith("xn--")) {
      return null;
    }
    return label.toLowerCase(Locale.ROOT) + "." + tld;
  }

  /** Returns the normal-order {@code .cz} domain for a vertices line, or null. */
  static String czDomain(String line) {
    String rev = reversedName(line);
    return rev != null && rev.startsWith("cz.") ? domain(rev, "cz") : null;
  }
}
