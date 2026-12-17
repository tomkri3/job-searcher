package cz.jobsearcher.store;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * Command line client of the app: {@code upload --url <base> --data data} and {@code download --url
 * <base> --out <dir>}. The API token is read from the environment variable {@code
 * JOBSEARCHER_API_TOKEN}, else from a {@code JOBSEARCHER_API_TOKEN=} line in {@code .env} in the
 * working directory (the repo root for {@code ./gradlew :store:run}); it is sent as {@code
 * Authorization: Bearer} and never printed.
 */
public final class BundleClient {
  static final String TOKEN_VAR = "JOBSEARCHER_API_TOKEN";

  private BundleClient() {}

  /** Runs a client command; returns the exit code (0 ok, 1 failed or mismatch, 2 usage). */
  public static int run(String[] args, PrintStream out, PrintStream err) {
    String cmd = args[0];
    String url = null;
    String data = "data";
    String outDir = null;
    try {
      for (int i = 1; i < args.length; i++) {
        switch (args[i]) {
          case "--url" -> url = args[++i];
          case "--data" -> data = args[++i];
          case "--out" -> outDir = args[++i];
          default -> {
            err.println("unknown argument " + args[i]);
            return 2;
          }
        }
      }
    } catch (ArrayIndexOutOfBoundsException e) {
      err.println("missing value for the last option");
      return 2;
    }
    boolean upload = cmd.equals("upload");
    if (url == null || (!upload && outDir == null)) {
      err.println(
          "usage: upload --url <base> [--data data] | download --url <base> --out <dir>"
              + " (token in env "
              + TOKEN_VAR
              + " or in .env)");
      return 2;
    }
    String token = token(System.getenv(TOKEN_VAR), Path.of(".env"));
    if (token == null) {
      err.println(TOKEN_VAR + " is not set (environment or a " + TOKEN_VAR + "= line in .env)");
      return 2;
    }
    try {
      return upload
          ? upload(url, Path.of(data), token, out, err)
          : download(url, Path.of(outDir), token, out, err);
    } catch (BundleException e) {
      err.println("refused: " + e.getMessage());
      return 1;
    } catch (IOException | InterruptedException e) {
      if (e instanceof InterruptedException) {
        Thread.currentThread().interrupt();
      }
      err.println("request failed: " + e);
      return 1;
    }
  }

  /** The token from {@code env}, else from the {@code .env} file; null when neither has one. */
  static String token(String env, Path dotEnv) {
    if (env != null && !env.isBlank()) {
      return env.strip();
    }
    if (Files.isRegularFile(dotEnv)) {
      try {
        for (String line : Files.readAllLines(dotEnv, StandardCharsets.UTF_8)) {
          String l = line.strip();
          if (l.startsWith(TOKEN_VAR + "=")) {
            String v = l.substring(TOKEN_VAR.length() + 1).strip();
            if (v.length() >= 2
                && (v.startsWith("\"") && v.endsWith("\"")
                    || v.startsWith("'") && v.endsWith("'"))) {
              v = v.substring(1, v.length() - 1);
            }
            if (!v.isEmpty()) {
              return v;
            }
          }
        }
      } catch (IOException e) {
        return null;
      }
    }
    return null;
  }

  private static HttpClient client() {
    return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
  }

  private static URI endpoint(String base, String path) {
    return URI.create(base.replaceAll("/+$", "") + path);
  }

  private static int upload(String url, Path data, String token, PrintStream out, PrintStream err)
      throws IOException, InterruptedException {
    if (!Files.isDirectory(data)) {
      err.println("data directory not found: " + data);
      return 2;
    }
    Path zip = Files.createTempFile("jobsearcher-bundle-", ".zip");
    try {
      DataBundle.Summary s;
      try (var os = Files.newOutputStream(zip)) {
        s = DataBundle.write(data, os);
      }
      out.printf(
          "bundle: %d files, %d bytes uncompressed, %d bytes zipped%n",
          s.entries(), s.bytes(), Files.size(zip));
      var req =
          HttpRequest.newBuilder(endpoint(url, "/api/data/upload"))
              .timeout(Duration.ofMinutes(60))
              .header("Authorization", "Bearer " + token)
              .header("Content-Type", "application/zip")
              .POST(HttpRequest.BodyPublishers.ofFile(zip))
              .build();
      HttpResponse<String> resp = client().send(req, HttpResponse.BodyHandlers.ofString());
      return printUpload(resp.statusCode(), resp.body(), out, err);
    } finally {
      Files.deleteIfExists(zip);
    }
  }

  static int printUpload(int status, String body, PrintStream out, PrintStream err) {
    JsonNode json;
    try {
      json = DataFiles.MAPPER.readTree(body);
    } catch (RuntimeException e) {
      err.println("HTTP " + status + ": " + abbreviate(body));
      return 1;
    }
    if (status != 200 && status != 422) {
      err.println("HTTP " + status + ": " + abbreviate(body));
      return 1;
    }
    JsonNode exported = json.path("exported");
    JsonNode verify = json.path("verify");
    JsonNode fileCounts = verify.path("fileCounts");
    JsonNode dbCounts = verify.path("dbCounts");
    for (var e : exported.properties()) {
      out.printf("export %-18s %d%n", e.getKey(), e.getValue().asLong());
    }
    for (var e : fileCounts.properties()) {
      out.printf(
          "verify %-18s files=%d db=%d%n",
          e.getKey(), e.getValue().asLong(), dbCounts.path(e.getKey()).asLong());
    }
    if (verify.path("ok").asBoolean(false) && status == 200) {
      out.println("verify OK");
      return 0;
    }
    for (JsonNode m : verify.path("mismatches")) {
      out.println("MISMATCH " + m.asString());
    }
    long total = verify.path("mismatchTotal").asLong(0);
    if (total > verify.path("mismatches").size()) {
      out.println("... " + total + " mismatches in total");
    }
    return 1;
  }

  private static int download(
      String url, Path outDir, String token, PrintStream out, PrintStream err)
      throws IOException, InterruptedException {
    if (Files.isDirectory(outDir)) {
      try (var s = Files.list(outDir)) {
        if (s.findAny().isPresent()) {
          err.println("output directory is not empty: " + outDir);
          return 2;
        }
      }
    }
    Files.createDirectories(outDir);
    var req =
        HttpRequest.newBuilder(endpoint(url, "/api/data/download"))
            .timeout(Duration.ofMinutes(60))
            .header("Authorization", "Bearer " + token)
            .GET()
            .build();
    HttpResponse<InputStream> resp = client().send(req, HttpResponse.BodyHandlers.ofInputStream());
    try (InputStream in = resp.body()) {
      if (resp.statusCode() != 200) {
        err.println(
            "HTTP "
                + resp.statusCode()
                + ": "
                + abbreviate(new String(in.readNBytes(2000), StandardCharsets.UTF_8)));
        return 1;
      }
      var s = DataBundle.extract(in, outDir, DataBundle.Limits.DEFAULT);
      out.printf("downloaded %d files, %d bytes into %s%n", s.entries(), s.bytes(), outDir);
      Map<String, Integer> perTop = new java.util.TreeMap<>();
      for (String n : DataBundle.listFiles(outDir)) {
        perTop.merge(n.substring(0, n.indexOf('/')), 1, Integer::sum);
      }
      perTop.forEach((k, v) -> out.printf("  %-24s %d files%n", k, v));
      return 0;
    }
  }

  private static String abbreviate(String s) {
    String t = s == null ? "" : s.strip();
    return t.length() > 500 ? t.substring(0, 500) + "..." : t;
  }
}
