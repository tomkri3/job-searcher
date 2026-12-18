package cz.jobsearcher.websites;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WebsiteMatcherTest {
  private static final CompanyRef ABC = new CompanyRef("12345678", "ABC Trade spol. s r. o.");

  @TempDir Path dir;

  static final class FakeSearch implements SearchProvider {
    final List<String> queries = new ArrayList<>();
    final List<SearchHit> hits;

    FakeSearch(SearchHit... hits) {
      this.hits = List.of(hits);
    }

    @Override
    public String name() {
      return "fake";
    }

    @Override
    public List<SearchHit> search(String query) {
      queries.add(query);
      return hits;
    }
  }

  private WebsiteMatcher matcher(FakeWeb web, SearchProvider s, MatcherConfig cfg) {
    return new WebsiteMatcher(web, s, web, new MatchCache(dir), cfg);
  }

  private static String home(String body, String... links) {
    StringBuilder sb = new StringBuilder("<html><head><title>Firma</title></head><body>" + body);
    for (String l : links) {
      sb.append("<a href=\"").append(l).append("\">link</a>");
    }
    return sb.append("</body></html>").toString();
  }

  @Test
  void guessConfirmsViaContactPageWithoutSearching() {
    FakeWeb web =
        new FakeWeb()
            .page("https://abctrade.cz/", home("Vítejte " + "x".repeat(50), "/kontakt", "/novinky"))
            .page("https://abctrade.cz/kontakt", home("Kontakt: IČ: 123 45 678"));
    FakeSearch s = new FakeSearch();
    MatchResult r = matcher(web, s, MatcherConfig.defaults()).match(ABC);

    assertThat(r.status()).isEqualTo(MatchStatus.CONFIRMED);
    assertThat(r.method()).isEqualTo(MatchMethod.DOMAIN_GUESS);
    assertThat(r.website()).isEqualTo("https://abctrade.cz");
    assertThat(r.evidenceUrl()).isEqualTo("https://abctrade.cz/kontakt");
    assertThat(r.httpFetches()).isEqualTo(2);
    assertThat(r.searches()).isZero();
    assertThat(s.queries).isEmpty();
    assertThat(r.fallbackTldsTried()).isFalse();
  }

  @Test
  void dnsFailureCostsNoHttp() {
    FakeWeb web = new FakeWeb();
    MatchResult r = matcher(web, null, MatcherConfig.defaults()).match(ABC);
    assertThat(r.status()).isEqualTo(MatchStatus.NOT_FOUND);
    assertThat(r.method()).isEqualTo(MatchMethod.NONE);
    assertThat(web.fetched).isEmpty();
    assertThat(r.candidates()).allMatch(c -> c.outcome() == CandidateOutcome.DNS_FAIL);
  }

  @Test
  void unverifiedGuessThenSearchConfirms() {
    FakeWeb web =
        new FakeWeb()
            .page("https://abctrade.cz/", home("Jiná firma " + "x".repeat(50)))
            .page("https://www.abc-trading.cz/", home("Hello IČO: 12345678"));
    FakeSearch s =
        new FakeSearch(
            new SearchHit("https://www.firmy.cz/detail/1", "ABC"),
            new SearchHit("https://www.abc-trading.cz/about", "ABC Trade"));
    MatchResult r = matcher(web, s, MatcherConfig.defaults()).match(ABC);

    assertThat(r.status()).isEqualTo(MatchStatus.CONFIRMED);
    assertThat(r.method()).isEqualTo(MatchMethod.SEARCH);
    assertThat(r.website()).isEqualTo("https://www.abc-trading.cz");
    assertThat(r.searches()).isEqualTo(1);
    assertThat(s.queries).containsExactly("12345678 abc trade");
    assertThat(web.fetched).doesNotContain("https://www.firmy.cz/");
    assertThat(r.candidates())
        .extracting(CandidateAttempt::outcome)
        .contains(CandidateOutcome.NO_ICO, CandidateOutcome.CONFIRMED);
  }

  @Test
  void unverifiedWhenNothingConfirms() {
    FakeWeb web =
        new FakeWeb().page("https://abctrade.cz/", home("Nothing here " + "x".repeat(50)));
    MatchResult r = matcher(web, new FakeSearch(), MatcherConfig.defaults()).match(ABC);
    assertThat(r.status()).isEqualTo(MatchStatus.UNVERIFIED);
    assertThat(r.method()).isEqualTo(MatchMethod.DOMAIN_GUESS);
    assertThat(r.website()).isEqualTo("https://abctrade.cz");
    assertThat(r.evidenceUrl()).isNull();
  }

  @Test
  void parkedPageIsNotAWebsite() {
    FakeWeb web =
        new FakeWeb()
            .page("https://abctrade.cz/", "<html><body>Tato doména je na prodej</body></html>");
    MatchResult r = matcher(web, null, MatcherConfig.defaults()).match(ABC);
    assertThat(r.status()).isEqualTo(MatchStatus.NOT_FOUND);
    assertThat(r.candidates()).anyMatch(c -> c.outcome() == CandidateOutcome.PARKED);
  }

  @Test
  void blockedIsRecorded() {
    FakeWeb web = new FakeWeb();
    web.dnsHosts.add("abctrade.cz");
    web.pages.put("https://abctrade.cz/", new FetchResult.Blocked("robots"));
    MatchResult r = matcher(web, null, MatcherConfig.defaults()).match(ABC);
    assertThat(r.candidates()).anyMatch(c -> c.outcome() == CandidateOutcome.BLOCKED);
    assertThat(r.status()).isEqualTo(MatchStatus.NOT_FOUND);
  }

  @Test
  void redirectToOtherDomainIsRecordedAndUsed() {
    FakeWeb web =
        new FakeWeb()
            .page("https://abctrade.cz/", "https://group-site.com/en/", home("IČ: 12345678"));
    MatchResult r = matcher(web, null, MatcherConfig.defaults()).match(ABC);
    assertThat(r.status()).isEqualTo(MatchStatus.CONFIRMED);
    assertThat(r.website()).isEqualTo("https://group-site.com");
    assertThat(r.candidates().get(0).redirectedToDomain()).isEqualTo("group-site.com");
  }

  @Test
  void fallbackTldsOnlyWhenConfigured() {
    FakeWeb web = new FakeWeb().page("https://abctrade.com/", home("IČ: 12345678"));
    assertThat(matcher(web, null, new MatcherConfig(12, List.of(), 8, 3, true)).match(ABC).status())
        .isEqualTo(MatchStatus.NOT_FOUND);
    MatcherConfig cfg = new MatcherConfig(5, List.of("com", "eu"), 4, 3, true);
    CompanyRef other = new CompanyRef("12345678", "ABC Trade spol. s r. o.");
    MatchResult r =
        new WebsiteMatcher(web, null, web, new MatchCache(dir.resolve("other")), cfg).match(other);
    assertThat(r.status()).isEqualTo(MatchStatus.CONFIRMED);
    assertThat(r.fallbackTldsTried()).isTrue();
  }

  @Test
  void subpageCapIsHonoured() {
    FakeWeb web =
        new FakeWeb()
            .page(
                "https://abctrade.cz/",
                home(
                    "x".repeat(50),
                    "/kontakt",
                    "/o-nas",
                    "/impressum",
                    "/fakturacni-udaje",
                    "/gdpr",
                    "/obchodni-podminky"));
    MatchResult r = matcher(web, null, new MatcherConfig(12, List.of(), 4, 3, true)).match(ABC);
    assertThat(r.httpFetches()).isEqualTo(1 + 4);
  }

  @Test
  void resultCacheSkipsFinishedCompanies() {
    FakeWeb web = new FakeWeb().page("https://abctrade.cz/", home("IČ: 12345678"));
    MatchResult first = matcher(web, null, MatcherConfig.defaults()).match(ABC);
    int fetched = web.fetched.size();
    MatchResult second = matcher(web, null, MatcherConfig.defaults()).match(ABC);
    assertThat(web.fetched).hasSize(fetched);
    assertThat(second).isEqualTo(first);
  }

  @Test
  void searchCacheAvoidsSecondLiveSearch() {
    FakeWeb web = new FakeWeb();
    FakeSearch s = new FakeSearch(new SearchHit("https://www.firmy.cz/x", "t"));
    MatchResult a = matcher(web, s, MatcherConfig.defaults()).match(ABC);
    assertThat(a.searches()).isEqualTo(1);
    // result cache removed, search cache kept
    try {
      java.nio.file.Files.delete(dir.resolve("results").resolve("12345678.json"));
    } catch (java.io.IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
    MatchResult b = matcher(web, s, MatcherConfig.defaults()).match(ABC);
    assertThat(b.searches()).isZero();
    assertThat(b.searchCacheHits()).isEqualTo(1);
    assertThat(s.queries).hasSize(1);
  }

  @Test
  void searchFailureIsNotCached() {
    SearchProvider failing =
        new SearchProvider() {
          public String name() {
            return "fail";
          }

          public List<SearchHit> search(String q) {
            throw new SearchException("boom");
          }
        };
    MatchResult r = matcher(new FakeWeb(), failing, MatcherConfig.defaults()).match(ABC);
    assertThat(r.status()).isEqualTo(MatchStatus.NOT_FOUND);
    assertThat(new MatchCache(dir).getResult("12345678")).isEmpty();
  }

  @Test
  void redirectsToSameDomainAreVerifiedOnce() {
    String html = home("Group " + "x".repeat(50), "/kontakt");
    FakeWeb web =
        new FakeWeb()
            .page("https://abctrade.cz/", "https://group.com/", html)
            .page("https://abc-trade.cz/", "https://group.com/", html)
            .page("https://group.com/kontakt", home("Kontakt " + "x".repeat(50)));
    MatchResult r = matcher(web, null, MatcherConfig.defaults()).match(ABC);
    assertThat(web.fetched.stream().filter("https://group.com/kontakt"::equals)).hasSize(1);
    assertThat(r.httpFetches()).isEqualTo(5); // home, kontakt, sitemap, robots, 2nd home
    CandidateAttempt second =
        r.candidates().stream()
            .filter(c -> c.domain().equals("abc-trade.cz"))
            .findFirst()
            .orElseThrow();
    assertThat(second.outcome()).isEqualTo(CandidateOutcome.NO_ICO);
    assertThat(second.redirectedToDomain()).isEqualTo("group.com");
    assertThat(second.detail()).contains("already verified");
  }

  private static final CompanyRef ZOR = new CompanyRef("12345678", "Zorbex Machines s.r.o.");
  private static final String FILLER = " lorem ipsum".repeat(10);

  private MatchResult runSearch(CompanyRef c, FakeWeb web, SearchHit... hits) {
    return matcher(web, new FakeSearch(hits), MatcherConfig.defaults()).match(c);
  }

  @Test
  void unverifiedSearchHitWithUnrelatedDomainIsDiscarded() {
    FakeWeb web = new FakeWeb().page("https://unrelated-portal.cz/", home("Portal" + FILLER));
    MatchResult r = runSearch(ZOR, web, new SearchHit("https://unrelated-portal.cz/x", "t"));
    assertThat(r.status()).isEqualTo(MatchStatus.NOT_FOUND);
    assertThat(r.website()).isNull();
    assertThat(r.candidates()).anyMatch(c -> c.outcome() == CandidateOutcome.NOT_COMPANY_SITE);
  }

  @Test
  void unverifiedSearchHitResemblingTheNameIsKept() {
    FakeWeb web = new FakeWeb().page("https://zorbexshop.cz/", home("Shop" + FILLER));
    MatchResult r = runSearch(ZOR, web, new SearchHit("https://zorbexshop.cz/", "t"));
    assertThat(r.status()).isEqualTo(MatchStatus.UNVERIFIED);
    assertThat(r.method()).isEqualTo(MatchMethod.SEARCH);
    assertThat(r.website()).isEqualTo("https://zorbexshop.cz");
  }

  @Test
  void townNameDoesNotMakeADomainResemble() {
    FakeWeb web = new FakeWeb().page("https://dotace.townville.cz/", home("Grants" + FILLER));
    SearchHit hit = new SearchHit("https://dotace.townville.cz/x", "t");
    CompanyRef withTown = new CompanyRef("12345678", "Alfa Trade Townville s.r.o.", "Townville");
    assertThat(runSearch(withTown, web, hit).status()).isEqualTo(MatchStatus.NOT_FOUND);
    // without the municipality the town word looks like a distinctive name token
    CompanyRef noTown = new CompanyRef("12345678", "Alfa Trade Townville s.r.o.");
    MatchResult r =
        new WebsiteMatcher(
                web,
                new FakeSearch(hit),
                web,
                new MatchCache(dir.resolve("b")),
                MatcherConfig.defaults())
            .match(noTown);
    assertThat(r.status()).isEqualTo(MatchStatus.UNVERIFIED);
  }

  @Test
  void directoryPageIsRejectedEvenWhenNameMatchesAndIcoPresent() {
    FakeWeb web =
        new FakeWeb()
            .page(
                "https://zorbexregistry.cz/",
                home("IČO: 11111111, IČO: 22222222, IČO: 12345678" + FILLER));
    MatchResult r = runSearch(ZOR, web, new SearchHit("https://zorbexregistry.cz/", "t"));
    assertThat(r.status()).isEqualTo(MatchStatus.NOT_FOUND);
    assertThat(r.candidates())
        .anyMatch(c ->
            c.outcome() == CandidateOutcome.NOT_COMPANY_SITE && c.detail().contains("directory"));
  }

  @Test
  void governmentHostsAreNeverFetched() {
    assertThat(Domains.isGovernment("apps.sos.xx.gov")).isTrue();
    assertThat(Domains.isGovernment("portal.gov.cz")).isTrue();
    assertThat(Domains.isGovernment("gov.cz")).isTrue();
    assertThat(Domains.isGovernment("govern.cz")).isFalse();
    FakeWeb web = new FakeWeb();
    MatchResult r =
        runSearch(
            ZOR,
            web,
            new SearchHit("https://apps.sos.xx.gov/c/1", "t"),
            new SearchHit("https://portal.gov.cz/c/1", "t"));
    assertThat(r.status()).isEqualTo(MatchStatus.NOT_FOUND);
    assertThat(web.fetched).isEmpty();
  }

  @Test
  void icoOnExactHitUrlConfirmsWhenNameResembles() {
    FakeWeb web =
        new FakeWeb()
            .page("https://zorbexshop.cz/", home("Shop" + FILLER))
            .page("https://zorbexshop.cz/zakladni-udaje", home("IČO: 12345678"));
    MatchResult r = runSearch(ZOR, web, new SearchHit("https://zorbexshop.cz/zakladni-udaje", "t"));
    assertThat(r.status()).isEqualTo(MatchStatus.CONFIRMED);
    assertThat(r.method()).isEqualTo(MatchMethod.SEARCH);
    assertThat(r.evidenceUrl()).isEqualTo("https://zorbexshop.cz/zakladni-udaje");
  }

  @Test
  void icoOnHitUrlOfUnrelatedDomainDoesNotConfirm() {
    FakeWeb web =
        new FakeWeb()
            .page("https://other-portal.cz/", home("Portal" + FILLER))
            .page("https://other-portal.cz/detail", home("IČO: 12345678"));
    MatchResult r = runSearch(ZOR, web, new SearchHit("https://other-portal.cz/detail", "t"));
    assertThat(r.status()).isEqualTo(MatchStatus.NOT_FOUND);
    assertThat(web.fetched).contains("https://other-portal.cz/detail");
  }

  @Test
  void olderCachedResultIsRecomputedWithoutNewSearch() {
    FakeWeb web = new FakeWeb().page("https://zorbexshop.cz/", home("Shop" + FILLER));
    FakeSearch s = new FakeSearch(new SearchHit("https://zorbexshop.cz/", "t"));
    MatchResult first = matcher(web, s, MatcherConfig.defaults()).match(ZOR);
    assertThat(first.matcherVersion()).isEqualTo(WebsiteMatcher.VERSION);
    MatchCache cache = new MatchCache(dir);
    cache.putResult(
        new MatchResult(
            "12345678",
            "old",
            "https://stale.cz",
            MatchStatus.UNVERIFIED,
            MatchMethod.SEARCH,
            null,
            List.of(),
            1,
            1,
            0,
            false,
            WebsiteMatcher.VERSION - 1));
    MatchResult again = matcher(web, s, MatcherConfig.defaults()).match(ZOR);
    assertThat(again.website()).isEqualTo("https://zorbexshop.cz");
    assertThat(again.matcherVersion()).isEqualTo(WebsiteMatcher.VERSION);
    assertThat(again.searches()).isZero();
    assertThat(again.searchCacheHits()).isEqualTo(1);
    assertThat(s.queries).hasSize(1);
  }

  private static final CompanyRef ZOR_ADDR =
      new CompanyRef(
          "12345678", "Zorbex Machines s.r.o.", "Townville", "Tichá", "1687/1", "700 30");

  @Test
  void nameAndAddressConfirmsAGuessAndIsRecorded() {
    FakeWeb web =
        new FakeWeb()
            .page(
                "https://zorbexmachines.cz/",
                home("Zorbex Machines, Tichá 1687/1, Townville" + FILLER));
    MatchResult r = matcher(web, null, MatcherConfig.defaults()).match(ZOR_ADDR);
    assertThat(r.status()).isEqualTo(MatchStatus.CONFIRMED);
    assertThat(r.evidenceType()).isEqualTo(EvidenceType.NAME_AND_ADDRESS);
    assertThat(r.candidates().get(0).evidenceType()).isEqualTo(EvidenceType.NAME_AND_ADDRESS);
  }

  @Test
  void icoEvidenceTypeIsRecorded() {
    FakeWeb web = new FakeWeb().page("https://abctrade.cz/", home("IČ: 12345678"));
    assertThat(matcher(web, null, MatcherConfig.defaults()).match(ABC).evidenceType())
        .isEqualTo(EvidenceType.ICO);
  }

  @Test
  void nameAndAddressDoesNotConfirmAnUnrelatedSearchDomain() {
    FakeWeb web =
        new FakeWeb()
            .page("https://other-portal.cz/", home("Zorbex Machines, Tichá 1687/1" + FILLER));
    MatchResult r = runSearch(ZOR_ADDR, web, new SearchHit("https://other-portal.cz/", "t"));
    assertThat(r.status()).isEqualTo(MatchStatus.NOT_FOUND);
  }

  @Test
  void sitemapSuppliesPagesNotLinkedFromTheHome() {
    FakeWeb web =
        new FakeWeb()
            .page("https://zorbexmachines.cz/", home("Home" + FILLER))
            .page("https://zorbexmachines.cz/o-spolecnosti/zakladni-udaje", home("IČO: 12345678"));
    web.pages.put(
        "https://zorbexmachines.cz/sitemap.xml",
        new FetchResult.Page(
            200,
            "https://zorbexmachines.cz/sitemap.xml",
            "application/xml",
            "<urlset><url><loc>https://zorbexmachines.cz/novinky</loc></url>"
                + "<url><loc>https://zorbexmachines.cz/o-spolecnosti/zakladni-udaje</loc></url></urlset>"));
    MatchResult r = matcher(web, null, MatcherConfig.defaults()).match(ZOR);
    assertThat(r.status()).isEqualTo(MatchStatus.CONFIRMED);
    assertThat(r.evidenceUrl()).isEqualTo("https://zorbexmachines.cz/o-spolecnosti/zakladni-udaje");
    assertThat(web.fetched).doesNotContain("https://zorbexmachines.cz/novinky");
  }

  @Test
  void sitemapFoundThroughRobotsTxtAndSitemapIndex() {
    FakeWeb web =
        new FakeWeb()
            .page("https://zorbexmachines.cz/", home("Home" + FILLER))
            .page("https://zorbexmachines.cz/kontakty", home("IČ 12345678"));
    web.pages.put(
        "https://zorbexmachines.cz/robots.txt",
        new FetchResult.Page(
            200,
            "https://zorbexmachines.cz/robots.txt",
            "text/plain",
            "User-agent: *\nSitemap: https://zorbexmachines.cz/index.xml\n"));
    web.pages.put(
        "https://zorbexmachines.cz/index.xml",
        new FetchResult.Page(
            200,
            "https://zorbexmachines.cz/index.xml",
            "application/xml",
            "<sitemapindex><sitemap><loc>https://zorbexmachines.cz/pages.xml</loc></sitemap></sitemapindex>"));
    web.pages.put(
        "https://zorbexmachines.cz/pages.xml",
        new FetchResult.Page(
            200,
            "https://zorbexmachines.cz/pages.xml",
            "application/xml",
            "<urlset><url><loc>https://zorbexmachines.cz/kontakty</loc></url></urlset>"));
    MatchResult r = matcher(web, null, MatcherConfig.defaults()).match(ZOR);
    assertThat(r.status()).isEqualTo(MatchStatus.CONFIRMED);
    assertThat(r.evidenceUrl()).isEqualTo("https://zorbexmachines.cz/kontakty");
  }

  @Test
  void blockedApexFallsBackToWwwVariant() {
    FakeWeb web = new FakeWeb().page("https://www.abctrade.cz/", home("IČ: 12345678"));
    web.dnsHosts.add("abctrade.cz");
    web.pages.put("https://abctrade.cz/", new FetchResult.Blocked("robots.txt disallows"));
    MatchResult r = matcher(web, null, MatcherConfig.defaults()).match(ABC);
    assertThat(r.status()).isEqualTo(MatchStatus.CONFIRMED);
    assertThat(r.website()).isEqualTo("https://www.abctrade.cz");
  }

  @Test
  void httpFallbackAfterTlsFailure() {
    FakeWeb web = new FakeWeb().page("http://abctrade.cz/", home("IČ: 12345678"));
    MatchResult r = matcher(web, null, MatcherConfig.defaults()).match(ABC);
    assertThat(r.status()).isEqualTo(MatchStatus.CONFIRMED);
    assertThat(r.website()).isEqualTo("http://abctrade.cz");
  }

  @Test
  void contentTypeWithoutMediaTypeIsAccepted() {
    FakeWeb web = new FakeWeb();
    web.dnsHosts.add("abctrade.cz");
    web.pages.put(
        "https://abctrade.cz/",
        new FetchResult.Page(
            200, "https://abctrade.cz/", "charset=windows-1250", home("IČ: 12345678")));
    assertThat(matcher(web, null, MatcherConfig.defaults()).match(ABC).status())
        .isEqualTo(MatchStatus.CONFIRMED);
  }

  private static final class FakeSource implements CandidateSource {
    final List<String> out;
    int calls;

    FakeSource(String... out) {
      this.out = List.of(out);
    }

    public String name() {
      return "registry";
    }

    public List<String> candidates(CompanyRef c) {
      calls++;
      return out;
    }
  }

  @Test
  void sourceCandidateConfirmsBeforeSearch() {
    FakeWeb web = new FakeWeb().page("https://zorbex-shop.cz/", home("IČ: 12345678"));
    FakeSearch s = new FakeSearch(new SearchHit("https://zorbexsearch.cz/", "t"));
    var m =
        new WebsiteMatcher(
            web,
            s,
            web,
            new MatchCache(dir),
            MatcherConfig.defaults(),
            List.of(new FakeSource("zorbex-shop.cz")));
    MatchResult r = m.match(ZOR);
    assertThat(r.status()).isEqualTo(MatchStatus.CONFIRMED);
    assertThat(r.method()).isEqualTo(MatchMethod.SOURCE);
    assertThat(r.sourceName()).isEqualTo("registry");
    assertThat(s.queries).isEmpty();
  }

  @Test
  void sourceCandidatesFollowTheSameResemblanceRule() {
    FakeWeb web =
        new FakeWeb()
            .page("https://other-portal.cz/", home("Portal" + FILLER))
            .page("https://zorbexweb.cz/", home("Web" + FILLER));
    var m =
        new WebsiteMatcher(
            web,
            null,
            web,
            new MatchCache(dir),
            MatcherConfig.defaults(),
            List.of(new FakeSource("https://other-portal.cz/", "https://zorbexweb.cz/")));
    MatchResult r = m.match(ZOR);
    assertThat(r.candidates())
        .anyMatch(c ->
            c.source() == MatchMethod.SOURCE
                && c.domain().equals("other-portal.cz")
                && c.outcome() == CandidateOutcome.NOT_COMPANY_SITE);
    assertThat(r.status()).isEqualTo(MatchStatus.UNVERIFIED);
    assertThat(r.method()).isEqualTo(MatchMethod.SOURCE);
    assertThat(r.website()).isEqualTo("https://zorbexweb.cz");
  }

  @Test
  void allowSearchFalseSpendsNoSearchAndIsNotCached() {
    FakeWeb web = new FakeWeb();
    FakeSearch s = new FakeSearch(new SearchHit("https://zorbexshop.cz/", "t"));
    web.page("https://zorbexshop.cz/", home("IČ: 12345678"));
    var m = matcher(web, s, MatcherConfig.defaults());
    MatchResult none = m.match(ZOR, false);
    assertThat(none.status()).isEqualTo(MatchStatus.NOT_FOUND);
    assertThat(none.searches()).isZero();
    assertThat(s.queries).isEmpty();
    assertThat(new MatchCache(dir).getResult("12345678")).isEmpty();
    MatchResult later = m.match(ZOR);
    assertThat(later.status()).isEqualTo(MatchStatus.CONFIRMED);
    assertThat(later.searches()).isEqualTo(1);
    // a cached search is used even when searching is not allowed
    new java.io.File(dir.toFile(), "results/12345678.json").delete();
    MatchResult cachedSearch = m.match(ZOR, false);
    assertThat(cachedSearch.status()).isEqualTo(MatchStatus.CONFIRMED);
    assertThat(cachedSearch.searchCacheHits()).isEqualTo(1);
    assertThat(s.queries).hasSize(1);
  }

  @Test
  void versionIsFour() {
    assertThat(WebsiteMatcher.VERSION).isEqualTo(4);
  }

  @Test
  void searchHitOnListingPlatformSubdomainIsNeverFetched() {
    FakeWeb web =
        new FakeWeb().page("https://abctrade.sluzby.cz/", home("IČ: 123 45 678 " + "x".repeat(50)));
    FakeSearch s = new FakeSearch(new SearchHit("https://abctrade.sluzby.cz/", "ABC Trade"));
    MatchResult r = matcher(web, s, MatcherConfig.defaults()).match(ABC);
    assertThat(r.status()).isNotEqualTo(MatchStatus.CONFIRMED);
    assertThat(r.website()).isNull();
  }
}
