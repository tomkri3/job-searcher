package cz.jobsearcher.jobs;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.postgresql.ds.PGSimpleDataSource;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Loads the real MPSV file into a throwaway Postgres and writes the validation report.
 *
 * <pre>
 * ModelValidationMain --jdbc-url jdbc:postgresql://localhost:55432/postgres --user postgres
 *     --password pw [--data-dir data] [--config config/poc.properties] [--out
 *     data/validation/phase2] [--last-modified 2026-12-17T22:09:32Z]
 * </pre>
 */
public final class ModelValidationMain {
  private ModelValidationMain() {}

  public static void main(String[] args) throws Exception {
    Map<String, String> a = new LinkedHashMap<>();
    for (int i = 0; i + 1 < args.length; i += 2) {
      a.put(args[i].replaceFirst("^--", ""), args[i + 1]);
    }
    Path data = Path.of(a.getOrDefault("data-dir", "data"));
    Path config = Path.of(a.getOrDefault("config", "config/poc.properties"));
    Path out = Path.of(a.getOrDefault("out", "data/validation/phase2"));
    Instant lastModified = Instant.parse(a.getOrDefault("last-modified", "2026-12-17T22:09:32Z"));

    var ds = new PGSimpleDataSource();
    ds.setUrl(a.getOrDefault("jdbc-url", "jdbc:postgresql://localhost:55432/postgres"));
    ds.setUser(a.getOrDefault("user", "postgres"));
    ds.setPassword(a.getOrDefault("password", "pw"));

    Area area = Area.load(config, data.resolve("companies/companies.jsonl"));
    System.out.println("area municipality codes: " + area.municipalityCodes().size());
    JobModelLoader.migrate(ds);
    var language = LanguageMatch.load(config);
    var loader = new JobModelLoader(ds, area, language, ScoringConfig.load(config));
    int listed = loader.loadAreaList(data.resolve("companies/companies.jsonl"));
    LoadStats stats =
        loader.load(
            data.resolve("mpsv/volna-mista.json"), lastModified, data.resolve("res/res_data.csv"));
    System.out.printf(
        "loaded: seen %d new %d changed %d rejected %d in %d ms%n",
        stats.adsSeen, stats.adsNew, stats.adsChanged, stats.rejectedTotal(), stats.loadMillis);

    Map<String, Object> metrics;
    try (Connection c = ds.getConnection()) {
      metrics = new ModelReport(c, stats, language).build();
    }
    metrics.put("area_list_companies_loaded", listed);
    LoadStats again =
        loader.load(
            data.resolve("mpsv/volna-mista.json"), lastModified, data.resolve("res/res_data.csv"));
    var re = new LinkedHashMap<String, Object>();
    re.put("ads_seen", again.adsSeen);
    re.put("ads_new", again.adsNew);
    re.put("ads_changed", again.adsChanged);
    re.put("ads_unchanged", again.adsUnchanged);
    re.put("ads_closed", again.adsClosed);
    re.put("ads_rejected (same ads as first load)", again.rejectedTotal());
    re.put("seconds", again.loadMillis / 1000.0);
    metrics.put("12 idempotent second load of the same file", re);
    Files.createDirectories(out);
    var json = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();
    Files.writeString(
        out.resolve("model-metrics.json"),
        json.writeValueAsString(metrics),
        StandardCharsets.UTF_8);
    Files.writeString(
        out.resolve("model-report.md"),
        ModelReport.markdown(
            metrics,
            "Source: data/mpsv/volna-mista.json (HTTP Last-Modified "
                + lastModified
                + "). All ads loaded, not only the area. Area = at least one workplace in the"
                + " configured municipalities. No contact data is printed anywhere in this"
                + " report.",
            ForcedChanges.text(stats)),
        StandardCharsets.UTF_8);
    System.out.println("wrote " + out.toAbsolutePath());
  }
}
