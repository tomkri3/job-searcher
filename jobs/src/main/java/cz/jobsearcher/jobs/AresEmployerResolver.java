package cz.jobsearcher.jobs;

import cz.jobsearcher.companies.AresClient;
import cz.jobsearcher.companies.AresSubject;
import cz.jobsearcher.companies.Company;
import cz.jobsearcher.companies.LegalForm;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Resolves unknown employers through ARES, with {@code ares_subject} as the cache.
 *
 * <ul>
 *   <li>A cached hit is used without a request. A cached {@code not_found} is trusted for {@code
 *       recheck} (7 days), then looked up again.
 *   <li>Everything else is looked up over the network, one IČO at a time through the throttled
 *       {@link AresClient}, at most {@code maxLookups} per run. The rest waits for the next run.
 *       After 3 failed lookups in a row ARES counts as down and the remaining ones wait too.
 *   <li>A hit inserts a {@code company} row ({@code job_ad_employer}). Without a hit (not found,
 *       error, over the cap) a placeholder row is inserted instead (name from the ad, other fields
 *       null or neutral) and marked {@code needs_enrichment}, so the ads still load.
 *   <li>Placeholders from earlier runs compete for the same lookups, after the new employers; a hit
 *       fills the row in place. The IČO never changes.
 * </ul>
 */
public final class AresEmployerResolver implements EmployerResolver {
  private static final Logger LOG = LoggerFactory.getLogger(AresEmployerResolver.class);
  private static final int DOWN_AFTER_ERRORS = 3;

  public static final int DEFAULT_MAX_LOOKUPS = 300;
  public static final Duration DEFAULT_RECHECK = Duration.ofDays(7);

  private final DataSource ds;
  private final AresClient client;
  private final int maxLookups;
  private final Duration recheck;
  private final Clock clock;

  public AresEmployerResolver(
      DataSource ds, AresClient client, int maxLookups, Duration recheck, Clock clock) {
    this.ds = ds;
    this.client = client;
    this.maxLookups = maxLookups;
    this.recheck = recheck;
    this.clock = clock;
  }

  private record Candidate(String ico, String adName, boolean existing) {}

  private record Cached(String raw, boolean notFound, Instant fetchedAt) {}

  @Override
  public void resolve(Map<String, String> unknown, LoadStats stats)
      throws SQLException, InterruptedException {
    List<Candidate> todo = new ArrayList<>();
    new TreeMap<>(unknown).forEach((ico, name) -> todo.add(new Candidate(ico, name, false)));
    try (Connection c = ds.getConnection();
        var ps =
            c.prepareStatement(
                "select ico, name from company where needs_enrichment order by ico");
        ResultSet rs = ps.executeQuery()) {
      while (rs.next()) {
        if (!unknown.containsKey(rs.getString(1))) {
          todo.add(new Candidate(rs.getString(1), rs.getString(2), true));
        }
      }
    }
    int budget = maxLookups;
    int errorsInARow = 0;
    boolean down = false;
    for (Candidate cand : todo) {
      Cached cached = cached(cand.ico());
      String raw = null;
      if (cached != null && cached.raw() != null) {
        raw = cached.raw();
        stats.aresCacheHits++;
      } else if (cached != null
          && cached.notFound()
          && cached.fetchedAt().isAfter(clock.instant().minus(recheck))) {
        stats.aresCacheHits++;
      } else if (budget > 0 && !down) {
        budget--;
        stats.aresLookups++;
        try {
          Optional<String> fetched = client.fetchRaw(cand.ico());
          storeCache(cand.ico(), fetched.orElse(null));
          raw = fetched.orElse(null);
          errorsInARow = 0;
        } catch (IOException | RuntimeException e) {
          stats.aresErrors++;
          LOG.warn("ARES lookup of {} failed: {}", cand.ico(), e.toString());
          if (++errorsInARow >= DOWN_AFTER_ERRORS && !down) {
            down = true;
            LOG.warn("ARES failed {} times in a row; remaining lookups wait", errorsInARow);
          }
        }
      } else {
        stats.aresDeferred++;
      }
      apply(cand, raw, stats);
    }
    stats.aresRequests = client.requestCount();
    LOG.info(
        "employers: {} unknown + {} to enrich; ARES lookups {} (requests {}, errors {}, cache hits"
            + " {}, deferred {}); placeholders added {}, enriched {}",
        unknown.size(),
        todo.size() - unknown.size(),
        stats.aresLookups,
        stats.aresRequests,
        stats.aresErrors,
        stats.aresCacheHits,
        stats.aresDeferred,
        stats.employersPlaceholder,
        stats.employersEnriched);
  }

  /** Inserts or fills the company row from the raw ARES json, or inserts a placeholder. */
  private void apply(Candidate cand, String raw, LoadStats stats) throws SQLException {
    AresSubject subject = null;
    if (raw != null) {
      try {
        subject = AresClient.parse(raw);
      } catch (RuntimeException e) {
        LOG.warn("ARES json of {} does not parse: {}", cand.ico(), e.toString());
      }
    }
    try (Connection c = ds.getConnection()) {
      if (subject != null) {
        String name =
            subject.name() != null && !subject.name().isBlank() ? subject.name() : cand.adName();
        String form = subject.legalFormCode();
        if (cand.existing()) {
          try (PreparedStatement ps =
              c.prepareStatement(
                  "update company set name = ?, legal_form_code = ?, legal_form_label = ?,"
                      + " natural_person = ?, municipality_code = ?, municipality_name = ?,"
                      + " address_text = ?, postal_code = ?, ruian_address_code = ?,"
                      + " needs_enrichment = false, loaded_at = now() where ico = ?")) {
            int i = 1;
            ps.setString(i++, name(name, cand));
            ps.setString(i++, form);
            ps.setString(i++, form == null ? null : LegalForm.label(form));
            ps.setBoolean(i++, LegalForm.isNaturalPerson(form));
            ps.setString(i++, subject.municipalityCode());
            ps.setString(i++, subject.municipalityName());
            ps.setString(i++, subject.seatAddressText());
            ps.setString(i++, subject.postalCode());
            ps.setString(i++, subject.ruianAddressCode());
            ps.setString(i, cand.ico());
            ps.executeUpdate();
          }
          stats.employersEnriched++;
        } else {
          insert(
              c,
              new Company(
                  cand.ico(),
                  name(name, cand),
                  form,
                  form == null ? null : LegalForm.label(form),
                  LegalForm.isNaturalPerson(form),
                  null,
                  0,
                  null,
                  null,
                  null,
                  subject.municipalityCode(),
                  subject.municipalityName(),
                  subject.seatAddressText(),
                  subject.postalCode(),
                  subject.ruianAddressCode()),
              false);
          stats.employersAdded++;
        }
      } else if (!cand.existing()) {
        insert(
            c,
            new Company(
                cand.ico(),
                name(null, cand),
                null,
                null,
                false,
                null,
                0,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null),
            true);
        stats.employersPlaceholder++;
      }
    }
  }

  private static String name(String preferred, Candidate cand) {
    if (preferred != null && !preferred.isBlank()) {
      return preferred.strip();
    }
    if (cand.adName() != null && !cand.adName().isBlank()) {
      return cand.adName().strip();
    }
    return "IČO " + cand.ico();
  }

  private static void insert(Connection c, Company co, boolean placeholder) throws SQLException {
    try (PreparedStatement ps =
        c.prepareStatement(
            "insert into company (ico, name, legal_form_code, legal_form_label, natural_person,"
                + " min_employees, municipality_code, municipality_name, address_text,"
                + " postal_code, ruian_address_code, origin, needs_enrichment)"
                + " values (?,?,?,?,?,?,?,?,?,?,?,'job_ad_employer',?) on conflict (ico) do nothing")) {
      int i = 1;
      ps.setString(i++, co.ico());
      ps.setString(i++, co.name());
      ps.setString(i++, co.legalFormCode());
      ps.setString(i++, co.legalFormLabel());
      ps.setBoolean(i++, co.naturalPerson());
      ps.setInt(i++, co.minEmployees());
      ps.setString(i++, co.municipalityCode());
      ps.setString(i++, co.municipalityName());
      ps.setString(i++, co.addressText());
      ps.setString(i++, co.postalCode());
      ps.setString(i++, co.ruianAddressCode());
      ps.setBoolean(i, placeholder);
      ps.executeUpdate();
    }
  }

  private Cached cached(String ico) throws SQLException {
    try (Connection c = ds.getConnection();
        PreparedStatement ps =
            c.prepareStatement(
                "select raw::text, not_found, fetched_at from ares_subject where ico = ?")) {
      ps.setString(1, ico);
      try (ResultSet rs = ps.executeQuery()) {
        return rs.next()
            ? new Cached(rs.getString(1), rs.getBoolean(2), rs.getTimestamp(3).toInstant())
            : null;
      }
    }
  }

  /** Stores a hit (raw json) or a 404 (raw null) as the cache entry. */
  private void storeCache(String ico, String raw) throws SQLException {
    try (Connection c = ds.getConnection();
        PreparedStatement ps =
            c.prepareStatement(
                "insert into ares_subject (ico, raw, not_found, fetched_at)"
                    + " values (?, ?::jsonb, ?, ?) on conflict (ico) do update set raw ="
                    + " excluded.raw, not_found = excluded.not_found, fetched_at ="
                    + " excluded.fetched_at, loaded_at = now()")) {
      ps.setString(1, ico);
      ps.setString(2, raw);
      ps.setBoolean(3, raw == null);
      ps.setTimestamp(4, Timestamp.from(clock.instant()));
      ps.executeUpdate();
    }
  }
}
