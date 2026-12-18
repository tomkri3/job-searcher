package cz.jobsearcher.store;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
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

  /** One search-cache file. */
  record SearchFile(String cacheSet, String provider, String queryHash, Path path) {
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
        out.add(
            new Run(
                d.getFileName().toString(),
                "validation",
                d.resolve("results.jsonl"),
                d.resolve("run.json")));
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
                  f));
        }
      }
    }
    return out;
  }

  static String readText(Path p) {
    try {
      String s = Files.readString(p, StandardCharsets.UTF_8);
      return s.startsWith("﻿") ? s.substring(1) : s;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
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
