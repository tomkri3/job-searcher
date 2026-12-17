package cz.jobsearcher.sources;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.GZIPInputStream;

/** In-memory list of registered domains (for example {@code jerabynovotny.cz}), one per line. */
public final class DomainIndex {

  private final List<String> domains;

  public DomainIndex(List<String> domains) {
    this.domains = List.copyOf(domains);
  }

  /** Loads a plain or gzip ({@code .gz}) text file with one domain per line. */
  public static DomainIndex load(Path file) throws IOException {
    try (InputStream raw = Files.newInputStream(file);
        InputStream in = file.toString().endsWith(".gz") ? new GZIPInputStream(raw, 1 << 16) : raw;
        BufferedReader reader =
            new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8), 1 << 16)) {
      List<String> out = new ArrayList<>();
      String line;
      while ((line = reader.readLine()) != null) {
        String d = line.strip().toLowerCase(Locale.ROOT);
        if (!d.isEmpty() && !d.startsWith("#")) {
          out.add(d);
        }
      }
      return new DomainIndex(out);
    }
  }

  /** Loads and concatenates several domain files (for example one per TLD). */
  public static DomainIndex loadAll(List<Path> files) throws IOException {
    List<String> all = new ArrayList<>();
    for (Path f : files) {
      all.addAll(load(f).domains());
    }
    return new DomainIndex(all);
  }

  public List<String> domains() {
    return domains;
  }

  public int size() {
    return domains.size();
  }
}
