package cz.jobsearcher.boards.dobraprace;

import cz.jobsearcher.boards.BoardAd;
import cz.jobsearcher.boards.BoardContext;
import cz.jobsearcher.boards.BoardFetchException;
import cz.jobsearcher.boards.BoardFetcher;
import cz.jobsearcher.boards.BoardLocation;
import cz.jobsearcher.boards.BoardReadResult;
import cz.jobsearcher.boards.BoardReader;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.NodeVisitor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Reads dobraprace.cz: district listings ({@code ?list=N}) for ids, titles, localities and
 * employers, and the ad detail page for the full text, wage and JSON-LD fields.
 *
 * <p>The reply endpoint ({@code odpovedet.php}) is never requested, and the contact blocks of a
 * detail page are removed before anything is read from it.
 */
public class DobraPraceReader implements BoardReader {

  private static final String SOURCE = "dobraprace";
  private static final ObjectMapper MAPPER = JsonMapper.builder().build();
  private static final Pattern ID_IN_URL = Pattern.compile("/(\\d+)-[^/]*\\.html");
  private static final Pattern PARENS = Pattern.compile("\\s*\\([^)]*\\)");
  private static final Pattern THOUSANDS =
      Pattern.compile("(?<=\\d)[\\s\\u00a0]+(?=\\d{3}(?!\\d))");
  private static final Pattern NUMBER = Pattern.compile("\\d+(?:[.,]\\d+)?");
  private static final String CONTACT_BLOCKS =
      ".client__contacts, .client__responsible-person, .showPhoneNumberContact";
  private static final Set<String> BLOCKS =
      Set.of("p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol", "li", "tr", "table");

  @Override
  public String sourceCode() {
    return SOURCE;
  }

  /** One ad as listed. */
  record Entry(String id, String url, String title, String employer, String region) {}

  @Override
  public BoardReadResult read(BoardContext ctx) throws IOException, InterruptedException {
    List<String> warnings = new ArrayList<>();
    Set<String> seenIds = new LinkedHashSet<>();
    Set<String> goneIds = new LinkedHashSet<>();
    List<BoardAd> ads = new ArrayList<>();
    int listingRequests = 0;
    int detailRequests = 0;
    boolean complete = true;

    Map<String, Entry> inArea = new LinkedHashMap<>();
    try {
      for (String listingUrl : ctx.listingUrls()) {
        boolean naturalEnd = false;
        Set<String> urlIds = new LinkedHashSet<>();
        for (int page = 1; page <= ctx.maxListingPages(); page++) {
          BoardFetcher.Page p = ctx.fetcher().get(listingUrl.replace("{page}", "" + page));
          listingRequests++;
          if (p.status() == 404 || p.status() == 410) {
            if (page > 1) {
              naturalEnd = true;
            } else {
              warnings.add("listing " + listingUrl + " answered " + p.status());
            }
            break;
          }
          if (p.status() != 200) {
            warnings.add("listing page " + page + " of " + listingUrl + " answered " + p.status());
            break;
          }
          List<Entry> entries = parseListing(p.body());
          boolean anyNew = false;
          for (Entry e : entries) {
            anyNew |= urlIds.add(e.id());
            if (!inArea.containsKey(e.id()) && regionInArea(e.region(), ctx)) {
              inArea.put(e.id(), e);
              seenIds.add(e.id());
            }
          }
          // an empty page, or one that only repeats ads already read, is the end of the listing
          if (!anyNew) {
            naturalEnd = true;
            break;
          }
        }
        if (!naturalEnd) {
          complete = false;
          warnings.add("listing " + listingUrl + " not read to its end");
        }
      }

      int fetched = 0;
      for (Entry e : inArea.values()) {
        if (ctx.knownIds().contains(e.id())) {
          continue;
        }
        if (fetched >= ctx.maxDetails()) {
          break;
        }
        fetched++;
        BoardFetcher.Page p = ctx.fetcher().get(e.url());
        detailRequests++;
        if (p.status() == 404 || p.status() == 410) {
          goneIds.add(e.id());
          seenIds.remove(e.id());
          continue;
        }
        if (p.status() != 200) {
          warnings.add("detail " + e.id() + " answered " + p.status());
          continue;
        }
        try {
          ads.add(parseDetail(e, p.body()));
        } catch (RuntimeException ex) {
          warnings.add("detail " + e.id() + " failed to parse: " + ex.getMessage());
        }
      }
    } catch (BoardFetchException ex) {
      complete = false;
      warnings.add("fetching stopped: " + ex.getMessage());
    }
    return new BoardReadResult(
        ads, seenIds, goneIds, complete, listingRequests, detailRequests, warnings);
  }

  private static boolean regionInArea(String region, BoardContext ctx) {
    String locality = localityOf(region);
    return !locality.isEmpty() && ctx.localityInArea().test(locality);
  }

  /** "Town (okres X) (místo pracoviště)" becomes "Town". */
  static String localityOf(String regionTitle) {
    return PARENS.matcher(regionTitle == null ? "" : regionTitle).replaceAll("").strip();
  }

  static List<Entry> parseListing(String html) {
    Document doc = Jsoup.parse(html);
    List<Entry> out = new ArrayList<>();
    Set<String> ids = new LinkedHashSet<>();
    for (Element div : doc.select("div.jobOffer[id^=job]")) {
      String id = div.id().substring(3);
      if (!id.matches("\\d+") || !ids.add(id)) {
        continue;
      }
      Element titleEl = div.selectFirst(".joboffer__title");
      String url = div.attr("data-url");
      if (url.isEmpty() && titleEl != null) {
        url = titleEl.attr("href");
      }
      Element region = div.selectFirst(".joboffer__region[title]");
      Element employer = div.selectFirst(".joboffer__zadavatel[title]");
      out.add(
          new Entry(
              id,
              url,
              titleEl == null ? "" : titleEl.text().strip(),
              employer == null
                  ? null
                  : employer.attr("title").replaceFirst("^Zadavatel:\\s*", "").strip(),
              region == null ? "" : region.attr("title")));
    }
    return out;
  }

  private BoardAd parseDetail(Entry entry, String html) {
    Document doc = Jsoup.parse(html);
    JsonNode ld = jobPosting(doc);
    // contact blocks go before anything else is read
    doc.select(CONTACT_BLOCKS).remove();

    Matcher m = ID_IN_URL.matcher(entry.url());
    String id = m.find() ? m.group(1) : entry.id();

    String title = text(ld, "title");
    if (title == null || title.isBlank()) {
      Element h1 = doc.selectFirst("h1.page-title");
      title = h1 != null ? h1.text() : entry.title();
    }
    String employer = entry.employer();
    String ldEmployer = text(ld.path("hiringOrganization"), "name");
    if (ldEmployer != null && !ldEmployer.isBlank()) {
      employer = ldEmployer.strip();
    }

    String description = null;
    Element main = doc.selectFirst(".job-detail-text main");
    if (main == null) {
      main = doc.selectFirst(".job-detail-text");
    }
    if (main != null) {
      main.select(".job-system-info, .no-print, script, style").remove();
      description = plainText(main);
      if (description.isEmpty()) {
        description = null;
      }
    }

    Element wageEl = doc.selectFirst("li[title=Plat] .normal > span");
    String wageText = wageEl == null ? null : wageEl.text().strip();
    BigDecimal from = null;
    BigDecimal to = null;
    String unit = null;
    if (wageText != null && !wageText.isEmpty()) {
      unit =
          wageText.contains("za hodinu") ? "hour" : wageText.contains("za měsíc") ? "month" : null;
      List<BigDecimal> nums = numbers(wageText);
      String lower = wageText.toLowerCase();
      if (nums.size() >= 2) {
        from = nums.get(0);
        to = nums.get(1);
      } else if (nums.size() == 1) {
        if (lower.startsWith("od")) {
          from = nums.get(0);
        } else if (lower.startsWith("do") || lower.startsWith("až")) {
          to = nums.get(0);
        } else {
          from = nums.get(0);
          to = nums.get(0);
        }
      }
    } else {
      JsonNode val = ld.path("baseSalary").path("value");
      if (val.path("value").isNumber()) {
        from = val.path("value").decimalValue();
        to = from;
        String u = val.path("unitText").asString("");
        unit = u.equals("HOUR") ? "hour" : u.equals("MONTH") ? "month" : null;
      }
    }

    List<String> types = new ArrayList<>();
    Element typeLi = doc.selectFirst("li[title=\"Typ úvazku\"]");
    if (typeLi != null) {
      typeLi.select(".label-note").remove();
      for (String t : typeLi.text().split(",")) {
        if (!t.isBlank()) {
          types.add(t.strip());
        }
      }
    }

    List<BoardLocation> locations = new ArrayList<>();
    JsonNode jl = ld.path("jobLocation");
    List<JsonNode> places = new ArrayList<>();
    if (jl.isArray()) {
      jl.forEach(places::add);
    } else {
      places.add(jl);
    }
    for (JsonNode place : places) {
      String loc = text(place.path("address"), "addressLocality");
      if (loc != null && !loc.isBlank()) {
        locations.add(new BoardLocation(loc.strip(), null, null));
      }
    }
    if (locations.isEmpty()) {
      locations.add(new BoardLocation(localityOf(entry.region()), null, null));
    }

    ObjectNode raw = MAPPER.createObjectNode();
    if (ld.isObject()) {
      ObjectNode copy = ((ObjectNode) ld).deepCopy();
      copy.remove("description");
      raw.set("jsonLd", copy);
    }
    ObjectNode listing = raw.putObject("listing");
    listing.put("title", entry.title());
    listing.put("region", entry.region());
    listing.put("employer", entry.employer());
    if (wageText != null) {
      raw.put("wageText", wageText);
    }

    return new BoardAd(
        id,
        entry.url(),
        title.strip(),
        employer,
        null,
        description,
        locations,
        from,
        to,
        unit,
        types,
        date(text(ld, "datePosted")),
        date(text(ld, "validThrough")),
        raw);
  }

  private static JsonNode jobPosting(Document doc) {
    for (Element s : doc.select("script[type=\"application/ld+json\"]")) {
      try {
        JsonNode n = MAPPER.readTree(s.data());
        if (n.isObject() && "JobPosting".equals(n.path("@type").asString(""))) {
          return n;
        }
      } catch (RuntimeException ignored) {
        // another script block we cannot read; keep looking
      }
    }
    return MAPPER.createObjectNode();
  }

  private static String text(JsonNode n, String field) {
    JsonNode v = n.path(field);
    return v.isString() ? v.asString() : null;
  }

  /** The date part of an ISO date or date-time; the 9999 placeholder becomes null. */
  private static LocalDate date(String s) {
    if (s == null || s.length() < 10) {
      return null;
    }
    try {
      LocalDate d = LocalDate.parse(s.substring(0, 10));
      return d.getYear() >= 9000 ? null : d;
    } catch (RuntimeException e) {
      return null;
    }
  }

  private static List<BigDecimal> numbers(String s) {
    List<BigDecimal> out = new ArrayList<>();
    Matcher m = NUMBER.matcher(THOUSANDS.matcher(s).replaceAll(""));
    while (m.find()) {
      out.add(new BigDecimal(m.group().replace(',', '.')));
    }
    return out;
  }

  /** Plain text with line breaks for br and block elements, one blank line between blocks. */
  private static String plainText(Element root) {
    StringBuilder sb = new StringBuilder();
    root.traverse(
        new NodeVisitor() {
          @Override
          public void head(Node node, int depth) {
            if (node instanceof TextNode t) {
              sb.append(t.getWholeText().replaceAll("[\\s\\u00a0]+", " "));
            } else if (node instanceof Element e) {
              if (e.nameIs("br")) {
                sb.append('\n');
              } else if (BLOCKS.contains(e.normalName())) {
                sb.append("\n\n");
              }
            }
          }

          @Override
          public void tail(Node node, int depth) {
            if (node instanceof Element e && BLOCKS.contains(e.normalName())) {
              sb.append("\n\n");
            }
          }
        });
    StringBuilder out = new StringBuilder();
    int blank = 0;
    for (String line : sb.toString().split("\n", -1)) {
      String l = line.strip();
      if (l.isEmpty()) {
        blank++;
        continue;
      }
      if (out.length() > 0) {
        out.append(blank > 0 ? "\n\n" : "\n");
      }
      blank = 0;
      out.append(l);
    }
    return out.toString();
  }
}
