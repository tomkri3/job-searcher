package cz.jobsearcher.poc;

import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;

/** Run configuration, read from a private properties file. */
public record PocConfig(
    Path dataDir,
    int resMaxAgeDays,
    Set<String> districts,
    Set<String> municipalityNames,
    int minEmployees,
    boolean includeNotStated,
    int sampleSize,
    long sampleSeed,
    int matchConcurrency,
    int requestCapPerCompany,
    boolean aresEnrich,
    int searchMinEmployees,
    boolean searchSkipNaturalPersons,
    Path domainsDir,
    List<String> domainTlds,
    Path nrpzsFile,
    String braveBaseUrl) {

  public static final Path DEFAULT_FILE = Path.of("config", "poc.properties");
  public static final String API_KEY_NAME = "BRAVE_API_KEY";

  public static PocConfig load(Path file) {
    if (!Files.isRegularFile(file)) {
      throw new IllegalStateException(
          "Config file not found: "
              + file
              + " (copy config/poc.example.properties to config/poc.properties and edit it)");
    }
    Properties p = new Properties();
    try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
      p.load(r);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return fromProperties(p);
  }

  public static PocConfig fromProperties(Properties p) {
    return new PocConfig(
        Path.of(p.getProperty("data.dir", "data").trim()),
        Integer.parseInt(p.getProperty("res.maxAgeDays", "30").trim()),
        list(p.getProperty("filter.districts", "")),
        list(p.getProperty("filter.municipalityNames", "")),
        Integer.parseInt(p.getProperty("filter.minEmployees", "6").trim()),
        Boolean.parseBoolean(p.getProperty("filter.includeNotStated", "false").trim()),
        Integer.parseInt(p.getProperty("sample.size", "100").trim()),
        Long.parseLong(p.getProperty("sample.seed", "1").trim()),
        Integer.parseInt(p.getProperty("match.concurrency", "4").trim()),
        Integer.parseInt(p.getProperty("match.requestCapPerCompany", "40").trim()),
        Boolean.parseBoolean(p.getProperty("ares.enrich", "true").trim()),
        Integer.parseInt(p.getProperty("search.minEmployees", "10").trim()),
        Boolean.parseBoolean(p.getProperty("search.skipNaturalPersons", "true").trim()),
        Path.of(p.getProperty("domains.dir", "data/domains").trim()),
        List.copyOf(list(p.getProperty("sources.domainTlds", "cz"))),
        Path.of(p.getProperty("nrpzs.file", "data/registers/nrpzs/export-2026-12.csv").trim()),
        p.getProperty("search.braveBaseUrl", "https://api.search.brave.com").trim());
  }

  private static Set<String> list(String s) {
    var out = new LinkedHashSet<String>();
    Arrays.stream(s.split(",")).map(String::trim).filter(x -> !x.isEmpty()).forEach(out::add);
    return out;
  }

  public Path companiesFile() {
    return dataDir.resolve("companies").resolve("companies.jsonl");
  }

  public Path resCsv() {
    return dataDir.resolve("res").resolve("res_data.csv");
  }

  public Path validationDir() {
    return dataDir.resolve("validation");
  }

  public Path sampleFile() {
    return validationDir().resolve("sample.csv");
  }

  public Path labellingFile() {
    return validationDir().resolve("sample-for-labelling.csv");
  }

  public Path resultsCsv() {
    return validationDir().resolve("results.csv");
  }

  public Path resultsJsonl() {
    return validationDir().resolve("results.jsonl");
  }

  public Path runFile() {
    return validationDir().resolve("run.json");
  }

  public Path reportFile() {
    return validationDir().resolve("report.md");
  }

  public Path matchCacheDir() {
    return dataDir.resolve("match-cache");
  }

  public Path aresCacheDir() {
    return dataDir.resolve("ares-cache");
  }

  /** API key from the environment, else from a {@code BRAVE_API_KEY=} line in {@code dotenv}. */
  public static Optional<String> resolveApiKey(Map<String, String> env, Path dotenv) {
    String fromEnv = env.get(API_KEY_NAME);
    if (fromEnv != null && !fromEnv.isBlank()) {
      return Optional.of(fromEnv.trim());
    }
    if (dotenv == null || !Files.isRegularFile(dotenv)) {
      return Optional.empty();
    }
    try {
      List<String> lines = Files.readAllLines(dotenv, StandardCharsets.UTF_8);
      for (String line : lines) {
        String l = line.strip();
        if (l.startsWith("﻿")) {
          l = l.substring(1);
        }
        if (l.startsWith("export ")) {
          l = l.substring(7).strip();
        }
        if (l.isEmpty() || l.startsWith("#") || !l.startsWith(API_KEY_NAME + "=")) {
          continue;
        }
        String v = l.substring(API_KEY_NAME.length() + 1).strip();
        if (v.length() >= 2
            && (v.startsWith("\"") && v.endsWith("\"") || v.startsWith("'") && v.endsWith("'"))) {
          v = v.substring(1, v.length() - 1);
        }
        if (!v.isBlank()) {
          return Optional.of(v);
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return Optional.empty();
  }
}
