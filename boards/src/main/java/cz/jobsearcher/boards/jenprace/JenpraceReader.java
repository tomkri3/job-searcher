package cz.jobsearcher.boards.jenprace;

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
import org.jsoup.select.NodeVisitor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.json.JsonReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Reader for jenprace.cz. Reads region listings page by page ({@code ?page=N}, 100 ads a page),
 * then the detail pages of ads that are new and in the search area.
 *
 * <p>A page past the last one does not come back empty: the site redirects to the last page. A page
 * that brings no ad id not seen on an earlier page of the same listing therefore ends the listing.
 */
public class JenpraceReader implements BoardReader {

  private static final Logger log = LoggerFactory.getLogger(JenpraceReader.class);

  static final String SOURCE_CODE = "jenprace";

  private static final Pattern AD_ID = Pattern.compile("[a-z0-9]{6}");
  private static final Pattern ICO = Pattern.compile("IČO:\\s*(\\d{8})");
  private static final Pattern POSTAL = Pattern.compile("\\d{5}");
  private static final Set<String> CONTACT_KEYS =
      Set.of("contactpoint", "contact", "telephone", "phone", "email", "faxnumber");

  private static final ObjectMapper MAPPER =
      JsonMapper.builder().enable(JsonReadFeature.ALLOW_UNESCAPED_CONTROL_CHARS).build();

  @Override
  public String sourceCode() {
    return SOURCE_CODE;
  }

  /** One ad as the listing shows it. */
  record ListingEntry(String id, String url, String title, String employer, String locality) {}

  @Override
  public BoardReadResult read(BoardContext ctx) throws IOException, InterruptedException {
    List<String> warnings = new ArrayList<>();
    Map<String, ListingEntry> inArea = new LinkedHashMap<>();
    int listingRequests = 0;
    int detailRequests = 0;
    boolean complete = true;

    try {
      for (String template : ctx.listingUrls()) {
        Set<String> seenOnListing = new LinkedHashSet<>();
        boolean ended = false;
        for (int page = 1; page <= ctx.maxListingPages(); page++) {
          String url = template.replace("{page}", Integer.toString(page));
          BoardFetcher.Page response = ctx.fetcher().get(url);
          listingRequests++;
          if (response.status() != 200) {
            warnings.add("listing " + url + " answered " + response.status());
            complete = false;
            ended = true;
            break;
          }
          List<ListingEntry> entries = parseListing(response.body(), url);
          boolean anyNew = false;
          for (ListingEntry entry : entries) {
            if (!seenOnListing.add(entry.id())) {
              continue;
            }
            anyNew = true;
            if (!inArea.containsKey(entry.id()) && ctx.localityInArea().test(areaText(entry))) {
              inArea.put(entry.id(), entry);
            }
          }
          if (!anyNew) {
            ended = true;
            break;
          }
        }
        if (!ended) {
          complete = false;
          warnings.add("listing " + template + " not read to its end (page limit)");
        }
      }
    } catch (BoardFetchException e) {
      warnings.add("listing stopped: " + e.getMessage());
      return new BoardReadResult(
          List.of(),
          new LinkedHashSet<>(inArea.keySet()),
          Set.of(),
          false,
          listingRequests,
          detailRequests,
          warnings);
    } catch (IOException e) {
      warnings.add("listing failed: " + e.getMessage());
      return new BoardReadResult(
          List.of(),
          new LinkedHashSet<>(inArea.keySet()),
          Set.of(),
          false,
          listingRequests,
          detailRequests,
          warnings);
    }

    List<BoardAd> ads = new ArrayList<>();
    Set<String> gone = new LinkedHashSet<>();
    for (ListingEntry entry : inArea.values()) {
      if (ctx.knownIds().contains(entry.id())) {
        continue;
      }
      if (detailRequests >= ctx.maxDetails()) {
        break;
      }
      try {
        BoardFetcher.Page page = ctx.fetcher().get(entry.url());
        detailRequests++;
        if (page.status() == 404 || page.status() == 410) {
          gone.add(entry.id());
          continue;
        }
        if (page.status() != 200) {
          warnings.add("detail " + entry.id() + " answered " + page.status());
          continue;
        }
        BoardAd ad = parseDetail(page.body(), entry);
        if (ad == null) {
          warnings.add("detail " + entry.id() + " could not be parsed");
        } else {
          ads.add(ad);
        }
      } catch (BoardFetchException e) {
        warnings.add("detail fetching stopped: " + e.getMessage());
        complete = false;
        break;
      } catch (IOException e) {
        detailRequests++;
        warnings.add("detail " + entry.id() + " failed: " + e.getMessage());
      }
    }
    // Ads whose detail is gone are not live; keep seenIds to live ads only.
    Set<String> seen = new LinkedHashSet<>(inArea.keySet());
    seen.removeAll(gone);
    return new BoardReadResult(
        ads, seen, gone, complete, listingRequests, detailRequests, warnings);
  }

  /** The listing shows "Part, Town"; the area test takes "Town - Part". */
  private static String areaText(ListingEntry entry) {
    return townWithPart(entry.locality());
  }

  static String townWithPart(String locality) {
    int comma = locality.lastIndexOf(", ");
    if (comma < 0) {
      return locality;
    }
    return locality.substring(comma + 2) + " - " + locality.substring(0, comma);
  }

  static List<ListingEntry> parseListing(String html, String baseUrl) {
    Document doc = Jsoup.parse(html, baseUrl);
    List<ListingEntry> out = new ArrayList<>();
    for (Element article : doc.select("article[id]")) {
      String id = article.id();
      if (!AD_ID.matcher(id).matches()) {
        continue;
      }
      Element link = article.selectFirst("a.container-link[href]");
      if (link == null) {
        continue;
      }
      out.add(
          new ListingEntry(
              id,
              link.absUrl("href"),
              text(article.selectFirst(".offer-link")),
              text(article.selectFirst(".company-name")),
              text(article.selectFirst(".locality-name"))));
    }
    return out;
  }

  private static String text(Element e) {
    return e == null ? "" : e.text().strip();
  }

  /** Returns null when the page has no usable JobPosting. */
  BoardAd parseDetail(String html, ListingEntry entry) {
    Document doc = Jsoup.parse(html, entry.url());
    JsonNode posting = null;
    for (Element script : doc.select("script[type=application/ld+json]")) {
      try {
        JsonNode node = MAPPER.readTree(script.data());
        if (node != null && "JobPosting".equals(node.path("@type").asString())) {
          posting = node;
          break;
        }
      } catch (RuntimeException e) {
        log.debug("unreadable JSON-LD block in {}: {}", entry.id(), e.getMessage());
      }
    }
    if (posting == null) {
      return null;
    }

    String title = blankToNull(posting.path("title").asString(""));
    if (title == null) {
      title = blankToNull(entry.title());
    }
    if (title == null) {
      return null;
    }
    String employer = blankToNull(posting.path("hiringOrganization").path("name").asString(""));
    if (employer == null) {
      employer = blankToNull(entry.employer());
    }
    String description = htmlToText(posting.path("description").asString(""));
    String url = blankToNull(posting.path("url").asString(""));

    BigDecimal wageFrom = null;
    BigDecimal wageTo = null;
    String wageUnit = null;
    JsonNode value = posting.path("baseSalary").path("value");
    if (value.isObject()) {
      wageFrom = decimal(value.path("minValue"));
      wageTo = decimal(value.path("maxValue"));
      if (wageFrom == null && wageTo == null) {
        wageFrom = decimal(value.path("value"));
        wageTo = wageFrom;
      }
      String unit = value.path("unitText").asString("").toUpperCase(Locale.ROOT);
      switch (unit) {
        case "MONTH" -> wageUnit = "month";
        case "HOUR" -> wageUnit = "hour";
        case "" -> {}
        default -> {
          // Other units (day, week, year) are not comparable; keep no wage rather than a wrong one.
          wageFrom = null;
          wageTo = null;
        }
      }
    } else if (value.isNumber()) {
      wageFrom = value.decimalValue();
      wageTo = wageFrom;
    }

    List<BoardLocation> locations = locations(posting.path("jobLocation"), entry);

    return new BoardAd(
        entry.id(),
        url != null ? url : entry.url(),
        title,
        employer,
        ico(doc),
        description,
        locations,
        wageFrom,
        wageTo,
        wageUnit,
        employmentTypes(doc, posting),
        date(posting.path("datePosted")),
        date(posting.path("validThrough")),
        raw(posting, entry));
  }

  private static List<BoardLocation> locations(JsonNode jobLocation, ListingEntry entry) {
    List<BoardLocation> out = new ArrayList<>();
    List<JsonNode> places = new ArrayList<>();
    if (jobLocation.isArray()) {
      jobLocation.forEach(places::add);
    } else if (jobLocation.isObject()) {
      places.add(jobLocation);
    }
    String listingLocality = blankToNull(townWithPart(entry.locality()));
    for (JsonNode place : places) {
      JsonNode address = place.path("address");
      String locality = blankToNull(address.path("addressLocality").asString(""));
      if (locality == null) {
        continue;
      }
      // The listing knows the town part; the JSON-LD only the town.
      if (listingLocality != null
          && (listingLocality.equals(locality) || listingLocality.startsWith(locality + " - "))) {
        locality = listingLocality;
      }
      String postal = address.path("postalCode").asString("").replaceAll("\\s+", "");
      out.add(
          new BoardLocation(
              locality,
              POSTAL.matcher(postal).matches() ? postal : null,
              blankToNull(address.path("streetAddress").asString(""))));
    }
    if (out.isEmpty() && listingLocality != null) {
      out.add(new BoardLocation(listingLocality, null, null));
    }
    return out;
  }

  private static String ico(Document doc) {
    Element box = doc.selectFirst(".company-locality-box");
    if (box == null) {
      return null;
    }
    Matcher m = ICO.matcher(box.text());
    return m.find() ? m.group(1) : null;
  }

  private static List<String> employmentTypes(Document doc, JsonNode posting) {
    List<String> out = new ArrayList<>();
    Element label = doc.selectFirst("[data-cy=job-employment-type-floatBox-value]");
    if (label != null && !label.text().isBlank()) {
      for (String part : label.text().split(",")) {
        String p = part.strip().toLowerCase(Locale.ROOT);
        if (!p.isEmpty()) {
          out.add(p);
        }
      }
      return out;
    }
    JsonNode types = posting.path("employmentType");
    List<String> codes = new ArrayList<>();
    if (types.isArray()) {
      types.forEach(t -> codes.add(t.asString("")));
    } else if (types.isString()) {
      codes.add(types.asString());
    }
    for (String code : codes) {
      switch (code) {
        case "FULL_TIME" -> out.add("plný úvazek");
        case "PART_TIME" -> out.add("zkrácený úvazek");
        case "" -> {}
        default -> out.add(code.toLowerCase(Locale.ROOT).replace('_', ' '));
      }
    }
    return out;
  }

  private static ObjectNode raw(JsonNode posting, ListingEntry entry) {
    ObjectNode raw = MAPPER.createObjectNode();
    JsonNode copy = posting.deepCopy();
    stripContact(copy);
    raw.set("jsonLd", copy);
    ObjectNode listing = raw.putObject("listing");
    listing.put("id", entry.id());
    listing.put("url", entry.url());
    listing.put("title", entry.title());
    listing.put("employer", entry.employer());
    listing.put("locality", entry.locality());
    return raw;
  }

  private static void stripContact(JsonNode node) {
    if (node instanceof ObjectNode obj) {
      for (String name : List.copyOf(obj.propertyNames())) {
        if (CONTACT_KEYS.contains(name.toLowerCase(Locale.ROOT))) {
          obj.remove(name);
        } else {
          stripContact(obj.get(name));
        }
      }
    } else if (node != null && node.isArray()) {
      node.forEach(JenpraceReader::stripContact);
    }
  }

  private static BigDecimal decimal(JsonNode n) {
    if (n.isNumber()) {
      return n.decimalValue();
    }
    if (n.isString()) {
      try {
        return new BigDecimal(n.asString().replaceAll("\\s+", "").replace(',', '.'));
      } catch (NumberFormatException e) {
        return null;
      }
    }
    return null;
  }

  private static LocalDate date(JsonNode n) {
    String s = n.asString("");
    if (s.length() < 10) {
      return null;
    }
    try {
      LocalDate d = LocalDate.parse(s.substring(0, 10));
      // Placeholder expiry dates such as 9999-12-31.
      return d.getYear() >= 9000 ? null : d;
    } catch (RuntimeException e) {
      return null;
    }
  }

  private static String blankToNull(String s) {
    return s == null || s.isBlank() ? null : s.strip();
  }

  /** Converts ad HTML to plain text: paragraph breaks kept, list items as lines. */
  static String htmlToText(String html) {
    if (html == null || html.isBlank()) {
      return null;
    }
    StringBuilder sb = new StringBuilder();
    Jsoup.parseBodyFragment(html)
        .body()
        .traverse(
            new NodeVisitor() {
              @Override
              public void head(Node node, int depth) {
                if (node instanceof TextNode t) {
                  sb.append(t.getWholeText());
                } else if (node instanceof Element e) {
                  if (e.tagName().equals("br")) {
                    sb.append('\n');
                  } else if (e.tagName().equals("li")) {
                    sb.append("\n- ");
                  }
                }
              }

              @Override
              public void tail(Node node, int depth) {
                if (node instanceof Element e) {
                  switch (e.tagName()) {
                    case "p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol", "table" ->
                        sb.append("\n\n");
                    default -> {}
                  }
                }
              }
            });
    String text =
        sb.toString()
            .replace('\u00a0', ' ')
            .replaceAll("[ \\t]+", " ")
            .replaceAll(" ?\\n ?", "\n")
            .replaceAll("\\n{3,}", "\n\n")
            .strip();
    return text.isEmpty() ? null : text;
  }
}
