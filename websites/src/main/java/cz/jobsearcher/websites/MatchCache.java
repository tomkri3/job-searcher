package cz.jobsearcher.websites;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * On-disk JSON cache: search responses keyed by provider + normalised query, and final per-company
 * results keyed by IČO.
 */
public final class MatchCache {
  private static final JsonMapper MAPPER =
      JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();

  /** {@code raw} is the provider's full response as embedded JSON (absent in old files). */
  record SearchEntry(String provider, String query, List<SearchHit> hits, JsonNode raw) {}

  private final Path dir;

  public MatchCache(Path dir) {
    this.dir = dir;
  }

  static String normaliseQuery(String q) {
    return Text.fold(q).replaceAll("\\s+", " ").trim();
  }

  public Optional<MatchResult> getResult(String ico) {
    return read(resultPath(ico), MatchResult.class);
  }

  public void putResult(MatchResult r) {
    write(resultPath(r.ico()), r);
  }

  public Optional<List<SearchHit>> getSearch(String provider, String query) {
    return read(searchPath(provider, query), SearchEntry.class).map(SearchEntry::hits);
  }

  public void putSearch(String provider, String query, List<SearchHit> hits) {
    putSearch(provider, query, hits, null);
  }

  /** Also stores the raw response body (JSON text, embedded as JSON; null to omit). */
  public void putSearch(String provider, String query, List<SearchHit> hits, String rawJson) {
    JsonNode raw = null;
    if (rawJson != null && !rawJson.isBlank()) {
      try {
        raw = MAPPER.readTree(rawJson);
      } catch (RuntimeException e) {
        raw = MAPPER.valueToTree(rawJson); // not JSON: keep as a string
      }
    }
    write(searchPath(provider, query), new SearchEntry(provider, normaliseQuery(query), hits, raw));
  }

  private Path resultPath(String ico) {
    return dir.resolve("results").resolve(ico.replaceAll("[^0-9A-Za-z]", "_") + ".json");
  }

  private Path searchPath(String provider, String query) {
    try {
      byte[] h =
          MessageDigest.getInstance("SHA-256")
              .digest(normaliseQuery(query).getBytes(StandardCharsets.UTF_8));
      return dir.resolve("search")
          .resolve(provider.replaceAll("[^0-9A-Za-z_-]", "_"))
          .resolve(HexFormat.of().formatHex(h) + ".json");
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private <T> Optional<T> read(Path p, Class<T> type) {
    if (!Files.isRegularFile(p)) {
      return Optional.empty();
    }
    try {
      return Optional.of(MAPPER.readValue(Files.readString(p, StandardCharsets.UTF_8), type));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (RuntimeException e) {
      return Optional.empty(); // corrupt entry: treat as miss
    }
  }

  private void write(Path p, Object value) {
    try {
      Files.createDirectories(p.getParent());
      Path tmp = p.resolveSibling(p.getFileName() + ".tmp");
      Files.writeString(tmp, MAPPER.writeValueAsString(value), StandardCharsets.UTF_8);
      Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
