package cz.jobsearcher.poc;

import cz.jobsearcher.companies.AresClient;
import cz.jobsearcher.companies.AresSubject;
import cz.jobsearcher.companies.Company;
import cz.jobsearcher.companies.EmployeeBand;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Draws, enriches and persists the validation sample. */
public final class SampleService {
  private static final Logger LOG = LoggerFactory.getLogger(SampleService.class);

  static final List<String> HEADER =
      List.of(
          "ico",
          "res_name",
          "ares_name",
          "ares_active",
          "legal_form",
          "natural_person",
          "band",
          "address",
          "true_website",
          "truth_status",
          "truth_evidence_url",
          "truth_notes");

  static final List<String> LABELLING_HEADER =
      List.of(
          "ico",
          "name",
          "address",
          "true_website",
          "truth_status",
          "truth_evidence_url",
          "truth_notes");

  private SampleService() {}

  /** Seeded random sample, independent of the order of {@code all}; result sorted by IČO. */
  public static List<Company> draw(List<Company> all, int size, long seed) {
    var sorted = new ArrayList<>(all);
    sorted.sort(Comparator.comparing(Company::ico));
    java.util.Collections.shuffle(sorted, new Random(seed));
    var picked = new ArrayList<>(sorted.subList(0, Math.min(size, sorted.size())));
    picked.sort(Comparator.comparing(Company::ico));
    return picked;
  }

  /** Refuses to overwrite an existing sample unless forced, so ground truth is never lost. */
  public static void ensureWritable(Path sampleFile, boolean force) {
    if (Files.exists(sampleFile) && !force) {
      throw new IllegalStateException(
          sampleFile + " already exists; it may hold ground truth. Use --force to overwrite.");
    }
  }

  public static SampleRow toRow(Company c, Optional<AresSubject> ares) {
    return new SampleRow(
        c.ico(),
        c.name(),
        ares.map(AresSubject::name).orElse(""),
        ares.map(a -> String.valueOf(a.active())).orElse(""),
        c.legalFormLabel(),
        c.naturalPerson(),
        EmployeeBand.ofCode(c.katpoCode()).label(),
        c.addressText(),
        "",
        "",
        "",
        "");
  }

  public static List<SampleRow> enrich(List<Company> picked, AresClient ares) {
    var rows = new ArrayList<SampleRow>();
    int i = 0;
    for (Company c : picked) {
      Optional<AresSubject> subject = Optional.empty();
      if (ares != null) {
        try {
          subject = ares.fetch(c.ico());
        } catch (IOException e) {
          LOG.warn("ARES lookup failed for {}: {}", c.ico(), e.getMessage());
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new IllegalStateException("interrupted", e);
        }
      }
      rows.add(toRow(c, subject));
      if (++i % 20 == 0) {
        System.out.println("  ARES: " + i + "/" + picked.size());
      }
    }
    return rows;
  }

  public static void write(Path sampleFile, Path labellingFile, List<SampleRow> rows) {
    Csv.write(
        sampleFile,
        HEADER,
        rows.stream()
            .map(r ->
                List.of(
                    r.ico(),
                    r.resName(),
                    r.aresName(),
                    r.aresActive(),
                    r.legalForm(),
                    String.valueOf(r.naturalPerson()),
                    r.band(),
                    r.address(),
                    r.trueWebsite(),
                    r.truthStatus(),
                    r.truthEvidenceUrl(),
                    r.truthNotes()))
            .toList());
    Csv.write(
        labellingFile,
        LABELLING_HEADER,
        rows.stream()
            .map(r -> List.of(r.ico(), r.matchName(), r.address(), "", "", "", ""))
            .toList());
  }

  public static List<SampleRow> read(Path sampleFile) {
    var out = new ArrayList<SampleRow>();
    for (Map<String, String> m : Csv.readRecords(sampleFile)) {
      out.add(
          new SampleRow(
              m.get("ico"),
              m.getOrDefault("res_name", ""),
              m.getOrDefault("ares_name", ""),
              m.getOrDefault("ares_active", ""),
              m.getOrDefault("legal_form", ""),
              Boolean.parseBoolean(m.getOrDefault("natural_person", "false")),
              m.getOrDefault("band", ""),
              m.getOrDefault("address", ""),
              m.getOrDefault("true_website", ""),
              m.getOrDefault("truth_status", ""),
              m.getOrDefault("truth_evidence_url", ""),
              m.getOrDefault("truth_notes", "")));
    }
    return out;
  }
}
