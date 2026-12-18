package cz.jobsearcher.poc;

import cz.jobsearcher.websites.RawResponseCapture;
import cz.jobsearcher.websites.SearchException;
import cz.jobsearcher.websites.SearchHit;
import cz.jobsearcher.websites.SearchProvider;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Search results collected elsewhere (for example in a browser) and read from a JSON Lines file,
 * one object per company: {@code ico, engine, query, searchedAt, status, hits[]}. Makes no network
 * calls. Lookup is by the leading 8-digit IČO of the matcher's query, not by the exact query.
 *
 * <p>Status {@code ok} / {@code no_results} return the hits (possibly empty) and hand the original
 * JSON line to {@link RawResponseCapture}. A missing IČO or status {@code captcha} / {@code error}
 * throws {@link SearchException}: transient, so the matcher does not cache it. Lines that cannot be
 * parsed (a partially written last line) are skipped; when an IČO occurs twice the last line wins.
 */
public final class FileSearchProvider implements SearchProvider {
  public static final String DEFAULT_NAME = "seznam-chrome";

  private static final JsonMapper MAPPER = JsonMapper.builder().build();
  private static final Pattern LEADING_ICO = Pattern.compile("^\\s*(\\d{8})(?!\\d)");

  private record Entry(String status, List<SearchHit> hits, String rawLine) {}

  private final String name;
  private final Map<String, Entry> byIco = new HashMap<>();

  public FileSearchProvider(Path file) {
    this(file, DEFAULT_NAME);
  }

  public FileSearchProvider(Path file, String name) {
    this.name = name;
    List<String> lines;
    try {
      lines = Files.readAllLines(file, StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    for (String line : lines) {
      if (line.isBlank()) {
        continue;
      }
      try {
        JsonNode n = MAPPER.readTree(line);
        String ico = normaliseIco(n.path("ico").asString(""));
        if (ico == null) {
          continue;
        }
        var hits = new ArrayList<SearchHit>();
        for (JsonNode h : n.path("hits")) {
          String url = h.path("url").asString("");
          if (!url.isBlank()) {
            hits.add(new SearchHit(url, h.path("title").asString("")));
          }
        }
        byIco.put(ico, new Entry(n.path("status").asString("").toLowerCase(), hits, line));
      } catch (RuntimeException e) {
        // partially written or malformed line: ignore
      }
    }
  }

  static String normaliseIco(String raw) {
    String s = raw == null ? "" : raw.strip();
    if (!s.matches("\\d{1,8}")) {
      return null;
    }
    return "0".repeat(8 - s.length()) + s;
  }

  /** Number of companies with a usable line. */
  public int size() {
    return byIco.size();
  }

  @Override
  public String name() {
    return name;
  }

  @Override
  public List<SearchHit> search(String query) throws SearchException {
    Matcher m = LEADING_ICO.matcher(query == null ? "" : query);
    if (!m.find()) {
      throw new SearchException("query has no leading IČO: cannot look up in search file");
    }
    String ico = m.group(1);
    Entry e = byIco.get(ico);
    if (e == null) {
      throw new SearchException("no collected search result for " + ico);
    }
    if (!e.status().equals("ok") && !e.status().equals("no_results")) {
      throw new SearchException("collected search for " + ico + " has status " + e.status());
    }
    RawResponseCapture.set(e.rawLine());
    return e.hits();
  }
}
