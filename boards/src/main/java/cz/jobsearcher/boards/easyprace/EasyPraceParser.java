package cz.jobsearcher.boards.easyprace;

import cz.jobsearcher.boards.BoardLocation;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.NodeTraversor;
import org.jsoup.select.NodeVisitor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Pure parsing of easy-prace.cz pages; no network. */
final class EasyPraceParser {

  static final String BASE = "https://www.easy-prace.cz";

  /** Listing href prefix of ads re-published from Úřad práce (the regular ads use /nabidka/). */
  static final String LABOUR_OFFICE_PATH = "/volne-misto/";

  private static final ObjectMapper MAPPER = JsonMapper.builder().build();
  private static final Pattern ID_AT_END = Pattern.compile("/(\\d+)/?$");
  private static final Pattern SITEMAP_LOC =
      Pattern.compile("<loc>\\s*https?://[^<]*?/nabidka/[^<]*?/(\\d+)\\s*</loc>");
  private static final Pattern EMAIL =
      Pattern.compile("[\\w.+-]+\\s?(?:@|\\[at\\])\\s?[\\w-]+(?:\\.[\\w-]+)+");
  private static final Pattern PHONE =
      Pattern.compile(
          "(?<![\\d])(?:(?:\\+|00)\\d{3}[ .-]?)?\\d{3}[ .-]?\\d{3}[ .-]?\\d{3}(?![\\d])");
  private static final Set<String> CONTACT_KEYS =
      Set.of(
          "email",
          "telephone",
          "faxNumber",
          "contactPoint",
          "contactType",
          "author",
          "employmentUnit",
          "sameAs");
  private static final Map<String, String> EMPLOYMENT_TYPES =
      Map.of(
          "FULL_TIME", "plný úvazek",
          "PART_TIME", "zkrácený úvazek",
          "TEMPORARY", "dočasně",
          "CONTRACTOR", "na dohodu",
          "INTERN", "stáž",
          "VOLUNTEER", "dobrovolnictví",
          "OTHER", "jiné");

  private EasyPraceParser() {}

  /** One entry of a listing page. */
  record ListingItem(
      String id,
      String href,
      String title,
      String locality,
      String employer,
      String contract,
      String wage,
      boolean labourOffice) {

    String url() {
      return BASE + href;
    }
  }

  /** The parsed JSON-LD of a detail page. */
  record Detail(
      String title,
      String employer,
      String description,
      List<BoardLocation> locations,
      BigDecimal wageFrom,
      BigDecimal wageTo,
      String wageUnit,
      List<String> employmentTypes,
      LocalDate postedAt,
      LocalDate validUntil,
      ObjectNode jsonLd) {}

  static List<ListingItem> parseListing(String html) {
    Document doc = Jsoup.parse(html, BASE);
    List<ListingItem> items = new ArrayList<>();
    for (Element a : doc.select("a.NabidkaItem[href]")) {
      String href = a.attr("href");
      int cut = href.indexOf('?');
      if (cut >= 0) {
        href = href.substring(0, cut);
      }
      Matcher m = ID_AT_END.matcher(href);
      if (!m.find()) {
        continue;
      }
      String locality = text(a.selectFirst(".NabidkaItem-infoItem.is-locality"));
      List<String> info = new ArrayList<>();
      for (Element e : a.select(".NabidkaItem-infoItem:not(.is-locality)")) {
        info.add(text(e));
      }
      items.add(
          new ListingItem(
              m.group(1),
              href,
              text(a.selectFirst(".NabidkaItem-title")),
              locality,
              info.isEmpty() ? "" : info.get(0),
              info.size() < 2 ? "" : info.get(1),
              text(a.selectFirst(".NabidkaItem-label--success .NabidkaItem-labelValue")),
              href.startsWith(LABOUR_OFFICE_PATH)));
    }
    return items;
  }

  /** Ad ids found in the active-ads sitemap; null when it does not look like a complete one. */
  static Set<String> parseSitemap(String xml) {
    if (xml == null || !xml.contains("</urlset>")) {
      return null;
    }
    Set<String> ids = new LinkedHashSet<>();
    Matcher m = SITEMAP_LOC.matcher(xml);
    while (m.find()) {
      ids.add(m.group(1));
    }
    return ids.isEmpty() ? null : ids;
  }

  /** Parses the JobPosting JSON-LD of a detail page, or returns null when there is none. */
  static Detail parseDetail(String html) {
    Document doc = Jsoup.parse(html, BASE);
    JsonNode posting = null;
    for (Element script : doc.select("script[type=application/ld+json]")) {
      try {
        posting = findJobPosting(MAPPER.readTree(script.data()));
      } catch (RuntimeException e) {
        continue;
      }
      if (posting != null) {
        break;
      }
    }
    if (posting == null) {
      return null;
    }
    String title = clean(posting.path("title").asString(""));
    String employer = clean(posting.path("hiringOrganization").path("name").asString(""));
    String description = toPlainText(posting.path("description").asString(""));

    List<BoardLocation> locations = new ArrayList<>();
    JsonNode places = posting.path("jobLocation");
    if (places.isObject()) {
      places = MAPPER.createArrayNode().add(places);
    }
    for (JsonNode place : places) {
      BoardLocation loc = location(place.path("address"));
      if (loc != null && !locations.contains(loc)) {
        locations.add(loc);
      }
    }

    List<String> types = new ArrayList<>();
    JsonNode et = posting.path("employmentType");
    if (et.isString()) {
      et = MAPPER.createArrayNode().add(et.asString());
    }
    for (JsonNode t : et) {
      String code = t.asString("").trim();
      if (!code.isEmpty()) {
        types.add(EMPLOYMENT_TYPES.getOrDefault(code.toUpperCase(Locale.ROOT), code));
      }
    }

    BigDecimal from = null;
    BigDecimal to = null;
    String unit = null;
    JsonNode value = posting.path("baseSalary").path("value");
    if (value.isObject()) {
      unit = wageUnit(value.path("unitText").asString(""));
      from = number(value.path("minValue"));
      to = number(value.path("maxValue"));
      if (from == null && to == null) {
        from = number(value.path("value"));
        to = from;
      }
      if (unit == null) {
        from = null;
        to = null;
      }
    }

    ObjectNode ld = ((ObjectNode) posting.deepCopy());
    ld.remove("description");
    stripContacts(ld);

    return new Detail(
        title,
        employer,
        description,
        locations,
        from,
        to,
        unit,
        types,
        date(posting.path("datePosted").asString("")),
        date(posting.path("validThrough").asString("")),
        ld);
  }

  private static JsonNode findJobPosting(JsonNode node) {
    if (node == null) {
      return null;
    }
    if (node.isArray()) {
      for (JsonNode n : node) {
        JsonNode r = findJobPosting(n);
        if (r != null) {
          return r;
        }
      }
      return null;
    }
    if (!node.isObject()) {
      return null;
    }
    if ("JobPosting".equals(node.path("@type").asString(""))) {
      return node;
    }
    return findJobPosting(node.path("@graph"));
  }

  /**
   * Maps a PostalAddress. The board puts a town part into streetAddress as "Part, Town"; that
   * becomes "Town - Part" in the locality. Anything else in streetAddress is a street.
   */
  private static BoardLocation location(JsonNode address) {
    String town = clean(address.path("addressLocality").asString(""));
    if (town.isEmpty()) {
      return null;
    }
    String street = clean(address.path("streetAddress").asString(""));
    String postal = address.path("postalCode").asString("").replaceAll("\\s", "");
    if (!postal.matches("\\d{5}")) {
      postal = null;
    }
    String suffix = ", " + town;
    if (street.endsWith(suffix) && street.chars().noneMatch(Character::isDigit)) {
      String part = street.substring(0, street.length() - suffix.length()).trim();
      return new BoardLocation(part.isEmpty() ? town : town + " - " + part, postal, null);
    }
    return new BoardLocation(town, postal, street.isEmpty() ? null : street);
  }

  private static String wageUnit(String unitText) {
    return switch (unitText.trim().toUpperCase(Locale.ROOT)) {
      case "MONTH" -> "month";
      case "HOUR" -> "hour";
      default -> null;
    };
  }

  private static BigDecimal number(JsonNode n) {
    if (n.isNumber()) {
      return n.decimalValue();
    }
    if (n.isString()) {
      try {
        return new BigDecimal(n.asString().trim());
      } catch (NumberFormatException e) {
        return null;
      }
    }
    return null;
  }

  private static LocalDate date(String s) {
    if (s == null || s.length() < 10) {
      return null;
    }
    try {
      LocalDate d = LocalDate.parse(s.substring(0, 10));
      return d.getYear() >= 2100 || d.getYear() < 2000 ? null : d;
    } catch (RuntimeException e) {
      return null;
    }
  }

  private static void stripContacts(JsonNode node) {
    if (node.isObject()) {
      ObjectNode obj = (ObjectNode) node;
      for (String key : CONTACT_KEYS) {
        obj.remove(key);
      }
      Iterator<JsonNode> it = obj.values().iterator();
      while (it.hasNext()) {
        JsonNode child = it.next();
        if (child.isString()) {
          continue;
        }
        stripContacts(child);
      }
    } else if (node.isArray()) {
      for (JsonNode child : node) {
        stripContacts(child);
      }
    }
  }

  /** HTML to plain text with paragraph breaks; e-mail addresses and phone numbers are removed. */
  static String toPlainText(String html) {
    if (html == null || html.isBlank()) {
      return "";
    }
    Document doc = Jsoup.parseBodyFragment(html);
    StringBuilder sb = new StringBuilder();
    NodeTraversor.traverse(
        new NodeVisitor() {
          @Override
          public void head(Node node, int depth) {
            if (node instanceof TextNode t) {
              sb.append(t.text());
            } else if (node instanceof Element e) {
              switch (e.normalName()) {
                case "br" -> sb.append('\n');
                case "li" -> sb.append("\n- ");
                case "p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol" ->
                    sb.append("\n\n");
                default -> {}
              }
            }
          }

          @Override
          public void tail(Node node, int depth) {
            if (node instanceof Element e) {
              switch (e.normalName()) {
                case "p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol" ->
                    sb.append("\n\n");
                default -> {}
              }
            }
          }
        },
        doc.body());
    String s = EMAIL.matcher(sb).replaceAll("");
    s = PHONE.matcher(s).replaceAll("");
    StringBuilder out = new StringBuilder();
    int blank = 0;
    for (String line : s.split("\n", -1)) {
      String l = line.replace(' ', ' ').replaceAll("[ \\t]+", " ").trim();
      if (l.isEmpty()) {
        blank++;
        continue;
      }
      if (!out.isEmpty()) {
        out.append(blank > 0 ? "\n\n" : "\n");
      }
      blank = 0;
      out.append(l);
    }
    return out.toString();
  }

  private static String text(Element e) {
    return e == null ? "" : clean(e.text());
  }

  private static String clean(String s) {
    return s == null ? "" : s.replace(' ', ' ').replaceAll("\\s+", " ").trim();
  }
}
