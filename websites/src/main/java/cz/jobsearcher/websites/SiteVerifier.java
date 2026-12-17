package cz.jobsearcher.websites;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

/**
 * Fetches a home page and likely sub-pages (linked, then from the sitemap) and looks for evidence
 * that the site belongs to the company.
 */
final class SiteVerifier {

  record Verification(
      CandidateOutcome outcome,
      String finalUrl,
      String evidenceUrl,
      String detail,
      boolean transportFailure,
      EvidenceType evidenceType) {

    Verification(
        CandidateOutcome outcome,
        String finalUrl,
        String evidenceUrl,
        String detail,
        boolean transportFailure) {
      this(outcome, finalUrl, evidenceUrl, detail, transportFailure, null);
    }
  }

  /**
   * @param hitUrl exact search-hit / source URL to check in addition to the home page (nullable)
   * @param hitMayConfirm whether evidence on the hit URL may confirm (name resembles the domain)
   * @param nameAddressAllowed whether NAME_AND_ADDRESS may confirm on home page and sub-pages
   */
  record Options(String hitUrl, boolean hitMayConfirm, boolean nameAddressAllowed) {
    static final Options GUESS = new Options(null, false, true);
  }

  /** Link keywords in priority order (matched on folded href + anchor text). */
  private static final List<List<String>> KEYWORDS =
      List.of(
          List.of("kontakt", "contact"),
          List.of(
              "o-nas", "o nas", "o-spolecnosti", "o spolecnosti", "o-firme", "o firme", "about"),
          List.of("impressum"),
          List.of("fakturacn"),
          List.of("obchodni-podminky", "obchodni podminky", "vop"),
          List.of(
              "ochrana-osobnich",
              "ochrana osobnich",
              "gdpr",
              "osobni-udaje",
              "osobni udaje",
              "privacy"));

  private static final Pattern LOC = Pattern.compile("<loc>\\s*([^<\\s]+)\\s*</loc>");
  private static final Pattern ROBOTS_SITEMAP = Pattern.compile("(?im)^\\s*sitemap:\\s*(\\S+)");
  private static final int MAX_LOCS = 5000;
  private static final int MAX_CHILD_SITEMAPS = 2;

  /** Directory pages list many companies; this many distinct labelled IČOs marks one. */
  static final int DIRECTORY_ICO_COUNT = 3;

  private static final String DUP = "already verified: ";

  private final PageFetcher fetcher;
  private final int maxSubpages;
  private final EvidenceChecker checker;

  /** Registrable domain (after redirects) to its verification in this run. */
  private final Map<String, Verification> seen = new HashMap<>();

  SiteVerifier(PageFetcher fetcher, int maxSubpages, EvidenceChecker checker) {
    this.fetcher = fetcher;
    this.maxSubpages = maxSubpages;
    this.checker = checker;
  }

  Verification verify(String homeUrl, Options o) {
    Verification v = doVerify(homeUrl, o);
    if (v.detail() != null && v.detail().startsWith(DUP)) {
      return v;
    }
    String reg = v.finalUrl() == null ? null : Domains.registrable(Domains.host(v.finalUrl()));
    if (reg != null) {
      seen.putIfAbsent(reg, v);
    }
    return v;
  }

  private Verification doVerify(String homeUrl, Options o) {
    FetchResult r = fetcher.fetch(homeUrl);
    if (r instanceof FetchResult.Blocked b) {
      return new Verification(CandidateOutcome.BLOCKED, null, null, b.reason(), false);
    }
    if (r instanceof FetchResult.Failed f) {
      return new Verification(CandidateOutcome.FETCH_FAILED, null, null, f.reason(), true);
    }
    FetchResult.Page home = (FetchResult.Page) r;
    String finalUrl = home.finalUrl() == null ? homeUrl : home.finalUrl();
    if (!okHtml(home)) {
      return new Verification(
          CandidateOutcome.FETCH_FAILED,
          finalUrl,
          null,
          "HTTP " + home.status() + " " + home.contentType(),
          false);
    }
    String finalHost = Domains.host(finalUrl);
    if (finalHost != null && Domains.isAggregator(finalHost)) {
      return new Verification(
          CandidateOutcome.NOT_COMPANY_SITE,
          finalUrl,
          null,
          "aggregator / registry / government host",
          false);
    }
    String reg = Domains.registrable(finalHost);
    Verification earlier = reg == null ? null : seen.get(reg);
    if (earlier != null) {
      return new Verification(
          earlier.outcome(),
          finalUrl,
          earlier.evidenceUrl(),
          DUP + earlier.finalUrl(),
          false,
          earlier.evidenceType());
    }
    Document doc = Jsoup.parse(home.body() == null ? "" : home.body(), finalUrl);
    String text = doc.text();
    if (ParkedPageDetector.isParked(doc.title(), text)) {
      return new Verification(
          CandidateOutcome.PARKED, finalUrl, null, "parked / placeholder", false);
    }
    if (isDirectory(text)) {
      return directory(finalUrl, text);
    }
    EvidenceType ev = checker.check(text, o.nameAddressAllowed());
    if (ev != null) {
      return confirmed(finalUrl, finalUrl, ev);
    }
    Set<String> visited = new HashSet<>();
    visited.add(stripSlash(finalUrl));
    visited.add(stripSlash(homeUrl));
    if (o.hitUrl() != null
        && sameSite(finalUrl, o.hitUrl())
        && visited.add(stripSlash(o.hitUrl()))
        && fetcher.fetch(o.hitUrl()) instanceof FetchResult.Page p
        && okHtml(p)) {
      String t = Jsoup.parse(p.body() == null ? "" : p.body()).text();
      if (isDirectory(t)) {
        return directory(finalUrl, t);
      }
      EvidenceType hev = checker.check(t, o.hitMayConfirm());
      if (hev != null && o.hitMayConfirm()) {
        return confirmed(finalUrl, p.finalUrl() == null ? o.hitUrl() : p.finalUrl(), hev);
      }
    }
    int fetched = 0;
    for (String url : subpages(doc, finalUrl)) {
      if (fetched >= maxSubpages) {
        break;
      }
      if (!visited.add(stripSlash(url))) {
        continue;
      }
      fetched++;
      Verification v = checkSubpage(url, finalUrl, o);
      if (v != null) {
        return v;
      }
    }
    if (fetched < maxSubpages) {
      for (String url : sitemapPages(finalUrl)) {
        if (fetched >= maxSubpages) {
          break;
        }
        if (!visited.add(stripSlash(url))) {
          continue;
        }
        fetched++;
        Verification v = checkSubpage(url, finalUrl, o);
        if (v != null) {
          return v;
        }
      }
    }
    return new Verification(CandidateOutcome.NO_ICO, finalUrl, null, null, false);
  }

  /** Confirmation or directory verdict from a sub-page, or null to go on. */
  private Verification checkSubpage(String url, String finalUrl, Options o) {
    if (fetcher.fetch(url) instanceof FetchResult.Page p && okHtml(p)) {
      String t = Jsoup.parse(p.body() == null ? "" : p.body()).text();
      if (isDirectory(t)) {
        return directory(finalUrl, t);
      }
      EvidenceType ev = checker.check(t, o.nameAddressAllowed());
      if (ev != null) {
        return confirmed(finalUrl, p.finalUrl() == null ? url : p.finalUrl(), ev);
      }
    }
    return null;
  }

  private static Verification confirmed(String finalUrl, String evidenceUrl, EvidenceType type) {
    return new Verification(CandidateOutcome.CONFIRMED, finalUrl, evidenceUrl, null, false, type);
  }

  private static String stripSlash(String url) {
    return stripFragment(url).replaceAll("/+$", "");
  }

  private static boolean sameSite(String a, String b) {
    String ra = Domains.registrable(Domains.host(a));
    return ra != null && ra.equals(Domains.registrable(Domains.host(b)));
  }

  private static boolean okHtml(FetchResult.Page p) {
    return p.status() >= 200 && p.status() < 400 && isHtml(p);
  }

  private static boolean isDirectory(String text) {
    return IcoDetector.labelledIcos(text).size() >= DIRECTORY_ICO_COUNT;
  }

  private static Verification directory(String finalUrl, String text) {
    return new Verification(
        CandidateOutcome.NOT_COMPANY_SITE,
        finalUrl,
        null,
        "directory: " + IcoDetector.labelledIcos(text).size() + " distinct IČOs on a page",
        false);
  }

  /**
   * A content type without a media type (e.g. a bare charset) is given the benefit of the doubt.
   */
  private static boolean isHtml(FetchResult.Page p) {
    String ct = p.contentType();
    if (ct == null || ct.isBlank()) {
      return true;
    }
    String c = ct.toLowerCase();
    String mime = c.split(";")[0].trim();
    return mime.isEmpty() || !mime.contains("/") || c.contains("html") || mime.equals("text/plain");
  }

  private static int rank(String hay) {
    for (int i = 0; i < KEYWORDS.size(); i++) {
      if (KEYWORDS.get(i).stream().anyMatch(hay::contains)) {
        return i;
      }
    }
    return -1;
  }

  /** Same-site links ranked by keyword priority (uncapped; the caller caps). */
  List<String> subpages(Document doc, String homeUrl) {
    String homeHost = Domains.stripWww(Domains.host(homeUrl));
    List<List<String>> byRank = new ArrayList<>();
    for (int i = 0; i < KEYWORDS.size(); i++) {
      byRank.add(new ArrayList<>());
    }
    String homeNoFrag = stripFragment(homeUrl);
    for (Element a : doc.select("a[href]")) {
      String abs = stripFragment(a.absUrl("href"));
      if (!abs.startsWith("http")) {
        continue;
      }
      if (homeHost == null || !homeHost.equals(Domains.stripWww(Domains.host(abs)))) {
        continue;
      }
      if (abs.equals(homeNoFrag) || abs.equals(homeNoFrag + "/")) {
        continue;
      }
      int rank = rank(Text.fold(a.attr("href") + " " + a.text()));
      if (rank >= 0) {
        byRank.get(rank).add(abs);
      }
    }
    Set<String> out = new LinkedHashSet<>();
    byRank.forEach(out::addAll);
    return new ArrayList<>(out);
  }

  /** Keyword-matching same-site URLs from sitemap.xml (or the robots.txt Sitemap lines). */
  List<String> sitemapPages(String finalUrl) {
    String origin = Domains.origin(finalUrl);
    if (origin == null) {
      return List.of();
    }
    List<String> locs = readSitemap(origin + "/sitemap.xml");
    if (locs.isEmpty()
        && fetcher.fetch(origin + "/robots.txt") instanceof FetchResult.Page rp
        && rp.status() >= 200
        && rp.status() < 300
        && rp.body() != null) {
      Matcher m = ROBOTS_SITEMAP.matcher(rp.body());
      int n = 0;
      while (m.find() && n < MAX_CHILD_SITEMAPS && locs.isEmpty()) {
        String u = m.group(1);
        if (!u.equals(origin + "/sitemap.xml")) {
          locs = readSitemap(u);
          n++;
        }
      }
    }
    List<List<String>> byRank = new ArrayList<>();
    for (int i = 0; i < KEYWORDS.size(); i++) {
      byRank.add(new ArrayList<>());
    }
    for (String u : locs) {
      if (!sameSite(finalUrl, u)) {
        continue;
      }
      int rank = rank(Text.fold(u));
      if (rank >= 0) {
        byRank.get(rank).add(u);
      }
    }
    Set<String> out = new LinkedHashSet<>();
    byRank.forEach(out::addAll);
    return new ArrayList<>(out);
  }

  private List<String> readSitemap(String url) {
    if (!(fetcher.fetch(url) instanceof FetchResult.Page p)
        || p.status() != 200
        || p.body() == null) {
      return List.of();
    }
    List<String> locs = locs(p.body());
    if (!p.body().contains("<sitemapindex")) {
      return locs;
    }
    List<String> all = new ArrayList<>();
    for (String child : locs.stream().limit(MAX_CHILD_SITEMAPS).toList()) {
      if (fetcher.fetch(child) instanceof FetchResult.Page cp
          && cp.status() == 200
          && cp.body() != null) {
        all.addAll(locs(cp.body()));
      }
    }
    return all;
  }

  private static List<String> locs(String xml) {
    List<String> out = new ArrayList<>();
    Matcher m = LOC.matcher(xml);
    while (m.find() && out.size() < MAX_LOCS) {
      out.add(m.group(1).replace("&amp;", "&"));
    }
    return out;
  }

  private static String stripFragment(String url) {
    int i = url.indexOf('#');
    return i < 0 ? url : url.substring(0, i);
  }
}
