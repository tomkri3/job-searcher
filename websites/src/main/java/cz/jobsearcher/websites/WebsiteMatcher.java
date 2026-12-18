package cz.jobsearcher.websites;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Pipeline: (1) domain guesses, (2) candidate sources, (3) search by IČO; every candidate is
 * verified by IČO or by name + address, and results are cached on disk. Call {@link
 * #match(CompanyRef)}; finished companies are returned from the cache.
 */
public final class WebsiteMatcher {
  private static final Logger LOG = LoggerFactory.getLogger(WebsiteMatcher.class);

  /** Bump when matching logic changes; cached results with a lower version are recomputed. */
  public static final int VERSION = 4;

  private final PageFetcher fetcher;
  private final SearchProvider search; // nullable: search step skipped
  private final DnsChecker dns;
  private final MatchCache cache;
  private final MatcherConfig config;
  private final List<CandidateSource> sources;

  public WebsiteMatcher(
      PageFetcher fetcher,
      SearchProvider search,
      DnsChecker dns,
      MatchCache cache,
      MatcherConfig config) {
    this(fetcher, search, dns, cache, config, List.of());
  }

  public WebsiteMatcher(
      PageFetcher fetcher,
      SearchProvider search,
      DnsChecker dns,
      MatchCache cache,
      MatcherConfig config,
      List<CandidateSource> sources) {
    this.fetcher = fetcher;
    this.search = search;
    this.dns = dns;
    this.cache = cache;
    this.config = config;
    this.sources = List.copyOf(sources);
  }

  public MatchResult match(CompanyRef company) {
    return match(company, true);
  }

  /**
   * @param allowSearch whether a live search request may be spent on this company. A search already
   *     in the cache is still used. A result that could have used a search but was not allowed to
   *     is not cached unless it is CONFIRMED.
   */
  public MatchResult match(CompanyRef company, boolean allowSearch) {
    Optional<MatchResult> cached =
        cache.getResult(company.ico()).filter(r -> r.matcherVersion() >= VERSION);
    if (cached.isPresent()) {
      return cached.get();
    }
    return new Run(company, allowSearch).run();
  }

  private final class Run {
    final CompanyRef company;
    final boolean allowSearch;
    final AtomicInteger fetches = new AtomicInteger();
    final SiteVerifier verifier;
    final List<CandidateAttempt> attempts = new ArrayList<>();
    final Set<String> tried = new LinkedHashSet<>();
    boolean fallbackTried;
    boolean cacheable = true;
    int searches;
    int searchCacheHits;

    Run(CompanyRef company, boolean allowSearch) {
      this.company = company;
      this.allowSearch = allowSearch;
      this.verifier =
          new SiteVerifier(
              url -> {
                fetches.incrementAndGet();
                return fetcher.fetch(url);
              },
              config.maxSubpages(),
              new EvidenceChecker(company));
    }

    MatchResult run() {
      CandidateAttempt guessUnverified = null;
      CandidateAttempt sourceUnverified = null;
      CandidateAttempt searchUnverified = null;

      // 1. domain guesses
      for (GuessGenerator.Guess g : GuessGenerator.guesses(company, config)) {
        fallbackTried |= g.fallback();
        tried.add(g.domain());
        CandidateAttempt a =
            tryCandidate(
                g.domain(),
                List.of(g.domain(), "www." + g.domain()),
                true,
                MatchMethod.DOMAIN_GUESS,
                null,
                SiteVerifier.Options.GUESS);
        attempts.add(a);
        if (a.outcome() == CandidateOutcome.CONFIRMED) {
          return finish(a, MatchStatus.CONFIRMED, MatchMethod.DOMAIN_GUESS);
        }
        if (a.outcome() == CandidateOutcome.NO_ICO && guessUnverified == null) {
          guessUnverified = a;
        }
      }

      // 2. candidate sources
      for (CandidateSource source : sources) {
        List<String> raw;
        try {
          raw = source.candidates(company);
        } catch (RuntimeException e) {
          LOG.warn(
              "Candidate source {} failed for {}: {}", source.name(), company.ico(), e.toString());
          continue;
        }
        Map<String, String> byDomain = new LinkedHashMap<>(); // registrable -> url
        for (String c : raw == null ? List.<String>of() : raw) {
          String url = toUrl(c);
          String host = url == null ? null : Domains.host(url);
          if (host == null || Domains.isAggregator(host)) {
            continue;
          }
          byDomain.putIfAbsent(Domains.registrable(host), url);
        }
        for (Map.Entry<String, String> e : byDomain.entrySet()) {
          if (!tried.add(e.getKey())) {
            continue;
          }
          CandidateAttempt a =
              external(e.getKey(), e.getValue(), MatchMethod.SOURCE, source.name());
          attempts.add(a);
          if (a.outcome() == CandidateOutcome.CONFIRMED) {
            return finish(a, MatchStatus.CONFIRMED, MatchMethod.SOURCE);
          }
          if (a.outcome() == CandidateOutcome.NO_ICO && sourceUnverified == null) {
            sourceUnverified = a;
          }
        }
      }

      // 3. search by IČO
      List<SearchHit> hits = searchHits();
      if (hits != null) {
        Map<String, SearchHit> candidates = new LinkedHashMap<>(); // registrable -> first hit
        for (SearchHit h : hits) {
          String host = Domains.host(h.url());
          if (host == null || Domains.isAggregator(host)) {
            continue;
          }
          if (candidates.size() < config.maxSearchCandidates()) {
            candidates.putIfAbsent(Domains.registrable(host), h);
          }
        }
        for (Map.Entry<String, SearchHit> e : candidates.entrySet()) {
          if (!tried.add(e.getKey())) {
            continue;
          }
          CandidateAttempt a = external(e.getKey(), e.getValue().url(), MatchMethod.SEARCH, null);
          attempts.add(a);
          if (a.outcome() == CandidateOutcome.CONFIRMED) {
            return finish(a, MatchStatus.CONFIRMED, MatchMethod.SEARCH);
          }
          if (a.outcome() == CandidateOutcome.NO_ICO && searchUnverified == null) {
            searchUnverified = a;
          }
        }
      }

      // no confirmation: source > search (backed by an IČO query) > guess
      if (sourceUnverified != null) {
        return finish(sourceUnverified, MatchStatus.UNVERIFIED, MatchMethod.SOURCE);
      }
      if (searchUnverified != null) {
        return finish(searchUnverified, MatchStatus.UNVERIFIED, MatchMethod.SEARCH);
      }
      if (guessUnverified != null) {
        return finish(guessUnverified, MatchStatus.UNVERIFIED, MatchMethod.DOMAIN_GUESS);
      }
      return finish(null, MatchStatus.NOT_FOUND, MatchMethod.NONE);
    }

    /** Hits from the cache or a live search; null when no search is done or it failed. */
    List<SearchHit> searchHits() {
      if (search == null) {
        return null;
      }
      String query = company.ico();
      String sn = NameNormalizer.searchName(company.name());
      if (config.searchWithName() && !sn.isBlank()) {
        query = company.ico() + " " + sn;
      }
      Optional<List<SearchHit>> c = cache.getSearch(search.name(), query);
      if (c.isPresent()) {
        searchCacheHits++;
        return c.get();
      }
      if (!allowSearch) {
        cacheable = false; // not searched by choice: may be searched on a later run
        return null;
      }
      try {
        searches++;
        RawResponseCapture.clear();
        List<SearchHit> hits = search.search(query);
        cache.putSearch(search.name(), query, hits, RawResponseCapture.take());
        return hits;
      } catch (SearchException e) {
        LOG.warn("Search failed for {}: {}", company.ico(), e.getMessage());
        cacheable = false; // transient: do not freeze a NOT_FOUND
        return null;
      }
    }

    /** A source / search candidate: verified, and discarded if unverified and name-unrelated. */
    CandidateAttempt external(
        String registrable, String url, MatchMethod method, String sourceName) {
      String host = Domains.host(url);
      boolean bare = isBare(url);
      boolean resembles = NameSimilarity.resembles(registrable, company);
      List<String> hosts =
          bare && method == MatchMethod.SOURCE && !host.startsWith("www.")
              ? List.of(host, "www." + host)
              : List.of(host);
      CandidateAttempt a =
          tryCandidate(
              registrable,
              hosts,
              bare && method == MatchMethod.SOURCE,
              method,
              sourceName,
              new SiteVerifier.Options(bare ? null : url, resembles, resembles));
      if (a.outcome() == CandidateOutcome.NO_ICO
          && !resembles
          && !NameSimilarity.resembles(a.redirectedToDomain(), company)) {
        return new CandidateAttempt(
            a.domain(),
            a.source(),
            CandidateOutcome.NOT_COMPANY_SITE,
            a.finalUrl(),
            a.redirectedToDomain(),
            null,
            "domain does not resemble the company name",
            null,
            sourceName);
      }
      return a;
    }

    CandidateAttempt tryCandidate(
        String domain,
        List<String> hosts,
        boolean dnsCheck,
        MatchMethod source,
        String sourceName,
        SiteVerifier.Options options) {
      List<String> live = new ArrayList<>();
      for (String h : hosts) {
        if (!dnsCheck || dns.exists(h)) {
          live.add(h);
        }
      }
      if (live.isEmpty()) {
        return new CandidateAttempt(
            domain, source, CandidateOutcome.DNS_FAIL, null, null, null, null, null, sourceName);
      }
      // https then http for each host (apex and www): a TLS failure, robots.txt trouble or an error
      // page on one variant must not hide a working one. Stop at the first real verdict.
      SiteVerifier.Verification best = null;
      outer:
      for (String host : live) {
        for (String scheme : List.of("https://", "http://")) {
          SiteVerifier.Verification v = verifier.verify(scheme + host + "/", options);
          if (decisive(v.outcome())) {
            best = v;
            break outer;
          }
          if (best == null || score(v) > score(best)) {
            best = v;
          }
        }
      }
      String redirected = null;
      if (best.finalUrl() != null) {
        String reg = Domains.registrable(Domains.host(best.finalUrl()));
        if (reg != null && !reg.equals(Domains.registrable(domain))) {
          redirected = reg;
        }
      }
      return new CandidateAttempt(
          domain,
          source,
          best.outcome(),
          best.finalUrl(),
          redirected,
          best.evidenceUrl(),
          best.detail(),
          best.evidenceType(),
          sourceName);
    }

    MatchResult finish(CandidateAttempt chosen, MatchStatus status, MatchMethod method) {
      String website = chosen == null ? null : Domains.origin(chosen.finalUrl());
      MatchResult r =
          new MatchResult(
              company.ico(),
              company.name(),
              website,
              status,
              method,
              chosen == null ? null : chosen.evidenceUrl(),
              List.copyOf(attempts),
              fetches.get(),
              searches,
              searchCacheHits,
              fallbackTried,
              VERSION,
              status == MatchStatus.CONFIRMED && chosen != null ? chosen.evidenceType() : null,
              method == MatchMethod.SOURCE && chosen != null ? chosen.sourceName() : null);
      if (cacheable) {
        cache.putResult(r);
      }
      return r;
    }
  }

  private static boolean decisive(CandidateOutcome o) {
    return o == CandidateOutcome.CONFIRMED
        || o == CandidateOutcome.NO_ICO
        || o == CandidateOutcome.PARKED
        || o == CandidateOutcome.NOT_COMPANY_SITE;
  }

  private static int score(SiteVerifier.Verification v) {
    return v.finalUrl() != null ? 2 : v.outcome() == CandidateOutcome.BLOCKED ? 1 : 0;
  }

  /** Domain, host or URL from a source, as an absolute URL (null if unusable). */
  private static String toUrl(String candidate) {
    if (candidate == null || candidate.isBlank()) {
      return null;
    }
    String c = candidate.trim();
    return c.contains("://") ? c : "https://" + c;
  }

  private static boolean isBare(String url) {
    try {
      String p = java.net.URI.create(url).getPath();
      return p == null || p.isEmpty() || p.equals("/");
    } catch (IllegalArgumentException e) {
      return true;
    }
  }
}
