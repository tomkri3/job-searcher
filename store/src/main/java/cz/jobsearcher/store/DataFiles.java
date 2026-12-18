package cz.jobsearcher.store;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Knows the on-disk layout of the data directory; shared by the exporter and the verifier. */
final class DataFiles {
  static final JsonMapper MAPPER = JsonMapper.builder().build();

  private DataFiles() {}

  /** One match run: a validation run (jsonl of lines with a result) or a cache results dir. */
  record Run(String label, String kind, Path source, Path runJson) {}

  /** One search-cache file; {@code sourceFile} is set for phase2 files only (e.g. "01"). */
  record SearchFile(
      String cacheSet, String provider, String queryHash, Path path, String sourceFile) {
    String key() {
      return cacheSet + "/" + provider + "/" + queryHash;
    }
  }

  static Path companiesFile(Path data) {
    return data.resolve("companies").resolve("companies.jsonl");
  }

  static List<Path> list(Path dir, String glob) {
    if (!Files.isDirectory(dir)) {
      return List.of();
    }
    try (Stream<Path> s = Files.list(dir)) {
      return s.filter(Files::isRegularFile)
          .filter(p -> p.getFileSystem().getPathMatcher("glob:" + glob).matches(p.getFileName()))
          .sorted()
          .toList();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  static List<Path> subdirs(Path dir) {
    if (!Files.isDirectory(dir)) {
      return List.of();
    }
    try (Stream<Path> s = Files.list(dir)) {
      return s.filter(Files::isDirectory).sorted().toList();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  static List<Run> runs(Path data) {
    var out = new ArrayList<Run>();
    Path val = data.resolve("validation");
    if (Files.isRegularFile(val.resolve("results.jsonl"))) {
      out.add(
          new Run(
              "validation-root",
              "validation",
              val.resolve("results.jsonl"),
              val.resolve("run.json")));
    }
    for (Path d : subdirs(val)) {
      if (Files.isRegularFile(d.resolve("results.jsonl"))) {
        out.add(validationRun(d.getFileName().toString(), d));
      } else {
        // a sample set directory (validation/fresh/...): its runs are labelled "<set>/<run>"
        for (Path r : subdirs(d)) {
          if (Files.isRegularFile(r.resolve("results.jsonl"))) {
            out.add(validationRun(d.getFileName() + "/" + r.getFileName(), r));
          }
        }
      }
    }
    for (Path d : subdirs(data)) {
      if (d.getFileName().toString().startsWith("match-cache")
          && Files.isDirectory(d.resolve("results"))) {
        out.add(new Run(d.getFileName().toString(), "latest-cache", d.resolve("results"), null));
      }
    }
    return out;
  }

  private static Run validationRun(String label, Path dir) {
    return new Run(label, "validation", dir.resolve("results.jsonl"), dir.resolve("run.json"));
  }

  /** The sample set of the first validation sample (validation/sample.csv). */
  static final String ORIGINAL_SET = "original";

  /**
   * A validation sample set: the original one in validation/, others in validation/&lt;set&gt;/.
   */
  record SampleSet(String name, Path dir) {
    /** Prefix of file names relative to validation/: "" or "&lt;set&gt;/". */
    String prefix() {
      return ORIGINAL_SET.equals(name) ? "" : name + "/";
    }
  }

  /** The original set, then every validation/&lt;dir&gt; that holds a sample.csv. */
  static List<SampleSet> sampleSets(Path data) {
    Path val = data.resolve("validation");
    var out = new ArrayList<SampleSet>();
    out.add(new SampleSet(ORIGINAL_SET, val));
    for (Path d : subdirs(val)) {
      if (Files.isRegularFile(d.resolve("sample.csv"))
          && !ORIGINAL_SET.equals(d.getFileName().toString())) {
        out.add(new SampleSet(d.getFileName().toString(), d));
      }
    }
    return out;
  }

  /** Report label (file name without "report-" and ".md", prefixed by the set) to file. */
  static java.util.Map<String, Path> reportFiles(Path data) {
    var out = new java.util.TreeMap<String, Path>();
    for (SampleSet set : sampleSets(data)) {
      for (Path f : list(set.dir(), "report-*.md")) {
        String n = f.getFileName().toString();
        out.put(set.prefix() + n.substring("report-".length(), n.length() - ".md".length()), f);
      }
    }
    return out;
  }

  static final String PHASE2_SEARCH_SET = "phase2-aggregator-search";

  static Path jobSourcesFile(Path data) {
    return data.resolve("phase2").resolve("job-sources.csv");
  }

  /** Calls {@code sink} with the result node of every result in the run (and its envelope). */
  static void forEachResult(Run run, Consumer<JsonNode> sink) {
    try {
      if (Files.isDirectory(run.source())) {
        for (Path f : list(run.source(), "*.json")) {
          sink.accept(MAPPER.readTree(readText(f)));
        }
      } else {
        try (BufferedReader r = Files.newBufferedReader(run.source(), StandardCharsets.UTF_8)) {
          String line;
          while ((line = r.readLine()) != null) {
            if (!line.isBlank()) {
              sink.accept(MAPPER.readTree(line));
            }
          }
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  static JsonNode resultOf(JsonNode envelope) {
    return envelope.has("result") ? envelope.get("result") : envelope;
  }

  static List<SearchFile> searchFiles(Path data) {
    var out = new ArrayList<SearchFile>();
    for (Path set : subdirs(data)) {
      if (!set.getFileName().toString().startsWith("match-cache")) {
        continue;
      }
      for (Path prov : subdirs(set.resolve("search"))) {
        for (Path f : list(prov, "*.json")) {
          String n = f.getFileName().toString();
          out.add(
              new SearchFile(
                  set.getFileName().toString(),
                  prov.getFileName().toString(),
                  n.substring(0, n.length() - ".json".length()),
                  f,
                  null));
        }
      }
    }
    var seen = new java.util.HashSet<String>();
    for (Path f : list(data.resolve("phase2").resolve("aggregator-search"), "*.json")) {
      String n = f.getFileName().toString();
      String query = str(MAPPER.readTree(readText(f)), "query");
      var sf =
          new SearchFile(
              PHASE2_SEARCH_SET,
              "brave",
              queryHash(query),
              f,
              n.substring(0, n.length() - ".json".length()));
      if (seen.add(sf.key())) {
        out.add(sf);
      }
    }
    return out;
  }

  /**
   * Same key as the matcher's cache file name: sha-256 of the normalised query (diacritics
   * stripped, lower case, non-breaking spaces and whitespace runs collapsed to one space).
   */
  static String queryHash(String query) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256")
                  .digest(normaliseQuery(query).getBytes(StandardCharsets.UTF_8)));
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  static String normaliseQuery(String q) {
    if (q == null) {
      return "";
    }
    String n = Normalizer.normalize(q.replace('\u00a0', ' '), Normalizer.Form.NFD);
    return n.replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
  }

  static String readText(Path p) {
    try {
      String s = Files.readString(p, StandardCharsets.UTF_8);
      return s.startsWith("﻿") ? s.substring(1) : s;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /**
   * JSON text that jsonb accepts: Postgres cannot store the escape for NUL (backslash-u0000) in a
   * string, so each such escape (e.g. binary junk in a search snippet) becomes U+FFFD. Text without
   * it is returned unchanged. The verifier compares files after the same step.
   */
  static String jsonbSafe(String json) {
    if (!json.contains("\\u0000")) {
      return json;
    }
    var sb = new StringBuilder(json.length());
    int n = json.length();
    for (int i = 0; i < n; i++) {
      char c = json.charAt(i);
      if (c == '\\' && i + 1 < n) {
        if (json.startsWith("u0000", i + 1)) {
          sb.append("\\ufffd");
          i += 5;
        } else {
          sb.append(c).append(json.charAt(++i)); // any other escape, e.g. an escaped backslash
        }
      } else {
        sb.append(c);
      }
    }
    return sb.toString();
  }

  static Instant mtime(Path p) {
    try {
      return Files.getLastModifiedTime(p).toInstant();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  static String sha256(Path p) {
    try {
      return HexFormat.of()
          .formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p)));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Text of a scalar field, or null when missing, null or not a scalar. */
  static String str(JsonNode n, String field) {
    JsonNode v = n.get(field);
    if (v == null || v.isNull() || v.isArray() || v.isObject()) {
      return null;
    }
    return v.asString();
  }

  static Integer integer(JsonNode n, String field) {
    JsonNode v = n.get(field);
    return v == null || !v.isNumber() ? null : v.asInt();
  }

  static Long longVal(JsonNode n, String field) {
    JsonNode v = n.get(field);
    return v == null || !v.isNumber() ? null : v.asLong();
  }

  static Boolean bool(JsonNode n, String field) {
    JsonNode v = n.get(field);
    return v == null || !v.isBoolean() ? null : v.asBoolean();
  }

  static String blankToNull(String s) {
    return s == null || s.isBlank() ? null : s;
  }
}
