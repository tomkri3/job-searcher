package cz.jobsearcher.poc;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.json.JsonMapper;

/** Reads and writes results.csv / results.jsonl / run.json. */
public final class ResultsFile {
  private static final JsonMapper MAPPER =
      JsonMapper.builder()
          .disable(tools.jackson.databind.DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
          .build();

  private ResultsFile() {}

  public static void write(Path csv, Path jsonl, List<ResultRow> rows) {
    Csv.write(
        csv,
        List.of(
            "ico",
            "name",
            "status",
            "method",
            "website",
            "evidence_url",
            "http_fetches",
            "searches",
            "search_cache_hits",
            "elapsed_ms",
            "search_skipped_budget",
            "error"),
        rows.stream()
            .map(r ->
                List.of(
                    r.result().ico(),
                    r.result().name(),
                    r.result().status().name(),
                    r.result().method().name(),
                    nz(r.result().website()),
                    nz(r.result().evidenceUrl()),
                    String.valueOf(r.result().httpFetches()),
                    String.valueOf(r.result().searches()),
                    String.valueOf(r.result().searchCacheHits()),
                    String.valueOf(r.elapsedMs()),
                    String.valueOf(r.searchSkippedBudget()),
                    nz(r.error())))
            .toList());
    var sb = new StringBuilder();
    rows.forEach(r -> sb.append(MAPPER.writeValueAsString(r)).append('\n'));
    try {
      Files.writeString(jsonl, sb.toString(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  public static List<ResultRow> read(Path jsonl) {
    var out = new ArrayList<ResultRow>();
    try {
      for (String line : Files.readAllLines(jsonl, StandardCharsets.UTF_8)) {
        if (!line.isBlank()) {
          out.add(MAPPER.readValue(line, ResultRow.class));
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return out;
  }

  public static void writeRun(Path file, RunInfo info) {
    try {
      Files.writeString(file, MAPPER.writeValueAsString(info), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  public static RunInfo readRun(Path file) {
    if (!Files.isRegularFile(file)) {
      return null;
    }
    try {
      return MAPPER.readValue(Files.readString(file, StandardCharsets.UTF_8), RunInfo.class);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static String nz(String s) {
    return s == null ? "" : s;
  }
}
