package cz.jobsearcher.websites;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** URL / domain helpers and the (single, extendable) list of non-own-site domains. */
public final class Domains {
  private Domains() {}

  /**
   * Registries, aggregators, job boards, social networks and similar: never a company's own site.
   * Matched as host equal to, or a subdomain of, an entry. Extend here.
   */
  public static final Set<String> AGGREGATORS =
      Set.of(
          "firmy.cz",
          "zdravotniregistr.cz",
          "sluzby.cz",
          "kurzy.cz",
          "podnikatel.cz",
          "hlidacstatu.cz",
          "justice.cz",
          "ares.gov.cz",
          "finstat.cz",
          "finstat.sk",
          "finstat.com",
          "merk.cz",
          "idatabaze.cz",
          "zivefirmy.cz",
          "najisto.centrum.cz",
          "firmo.cz",
          "edb.cz",
          "jobs.cz",
          "prace.cz",
          "profesia.cz",
          "indeed.com",
          "jooble.org",
          "linkedin.com",
          "facebook.com",
          "instagram.com",
          "twitter.com",
          "x.com",
          "youtube.com",
          "wikipedia.org",
          "seznam.cz",
          "mapy.cz",
          "google.com",
          "google.cz",
          "bing.com",
          "obchodnirejstrik.cz",
          "rzp.cz",
          "mfcr.cz",
          "e-justice.europa.eu",
          "zoominfo.com",
          "dnb.com",
          "cylex.cz",
          "zlatestranky.cz",
          "europages.cz",
          "europages.com",
          "atmoskop.cz",
          "firmy.info",
          "tvoje-firma.cz",
          "rejstrik-firem.cz",
          "finance.cz",
          "pruvodce.cz",
          "cz.pinterest.com",
          "pinterest.com",
          "tiktok.com",
          "czso.cz",
          "vyhledavac.cz",
          "heureka.cz",
          "dobre-firmy.cz",
          "nejfirmy.cz",
          "firmy.centrum.cz",
          "centrum.cz");

  private static final List<String> SECOND_LEVEL =
      List.of("co", "com", "org", "net", "ac", "gov", "edu");

  /** Government domains ({@code .gov}, {@code .gov.cz} and subdomains). */
  public static boolean isGovernment(String host) {
    String h = host == null ? "" : host.toLowerCase(Locale.ROOT);
    return h.equals("gov") || h.endsWith(".gov") || h.equals("gov.cz") || h.endsWith(".gov.cz");
  }

  /** Registry, directory, social or government host: never a company's own site. */
  public static boolean isAggregator(String host) {
    String h = host == null ? "" : host.toLowerCase(Locale.ROOT);
    if (isGovernment(h)) {
      return true;
    }
    for (String a : AGGREGATORS) {
      if (h.equals(a) || h.endsWith("." + a)) {
        return true;
      }
    }
    return false;
  }

  /** Host of a URL, lowercase, or null if it cannot be parsed. */
  public static String host(String url) {
    try {
      String h = URI.create(url.trim()).getHost();
      return h == null ? null : h.toLowerCase(Locale.ROOT);
    } catch (Exception e) {
      return null;
    }
  }

  /** Registrable domain (heuristic: last two labels, three for co.uk style suffixes). */
  public static String registrable(String host) {
    if (host == null) {
      return null;
    }
    String[] l = host.toLowerCase(Locale.ROOT).split("\\.");
    if (l.length <= 2) {
      return host.toLowerCase(Locale.ROOT);
    }
    int keep = (l[l.length - 1].length() == 2 && SECOND_LEVEL.contains(l[l.length - 2])) ? 3 : 2;
    return String.join(".", java.util.Arrays.copyOfRange(l, l.length - keep, l.length));
  }

  /** Normalised origin, e.g. {@code https://www.example.cz}. Null if unparseable. */
  public static String origin(String url) {
    try {
      URI u = URI.create(url.trim());
      if (u.getHost() == null || u.getScheme() == null) {
        return null;
      }
      return u.getScheme().toLowerCase(Locale.ROOT) + "://" + u.getHost().toLowerCase(Locale.ROOT);
    } catch (Exception e) {
      return null;
    }
  }

  static String stripWww(String host) {
    return host != null && host.startsWith("www.") ? host.substring(4) : host;
  }
}
