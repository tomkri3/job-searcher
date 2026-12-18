package cz.jobsearcher.boards.easyprace;

import cz.jobsearcher.boards.BoardAd;
import cz.jobsearcher.boards.BoardContext;
import cz.jobsearcher.boards.BoardFetchException;
import cz.jobsearcher.boards.BoardFetcher;
import cz.jobsearcher.boards.BoardLocation;
import cz.jobsearcher.boards.BoardReadResult;
import cz.jobsearcher.boards.BoardReader;
import cz.jobsearcher.boards.easyprace.EasyPraceParser.Detail;
import cz.jobsearcher.boards.easyprace.EasyPraceParser.ListingItem;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Reader for easy-prace.cz.
 *
 * <p>Listings (newest first) give the in-area ads; the active-ads sitemap is the authority on which
 * known ads are still live. Ads re-published from Úřad práce (listing links under {@code
 * /volne-misto/}, ids that differ from the source's) are skipped because they are imported from the
 * source directly.
 */
public class EasyPraceReader implements BoardReader {

  static final String SITEMAP_URL =
      EasyPraceParser.BASE + "/data/sitemap/easyprace-aktivni-easy.xml";

  /** A sitemap larger than this is not used (the board's is about 1.6 MB). */
  static final int MAX_SITEMAP_CHARS = 5_000_000;

  private static final JsonMapper MAPPER = JsonMapper.builder().build();

  @Override
  public String sourceCode() {
    return "easyprace";
  }

  @Override
  public BoardReadResult read(BoardContext ctx) throws IOException, InterruptedException {
    Run run = new Run(ctx);
    run.go();
    return run.result();
  }

  private static final class Run {
    private final BoardContext ctx;
    private final BoardFetcher fetcher;
    private final Map<String, ListingItem> inArea = new LinkedHashMap<>();
    private final Set<String> seen = new LinkedHashSet<>();
    private final Set<String> gone = new LinkedHashSet<>();
    private final List<BoardAd> ads = new ArrayList<>();
    private final List<String> warnings = new ArrayList<>();
    private boolean complete;
    private int listingRequests;
    private int detailRequests;
    private boolean aborted;

    Run(BoardContext ctx) {
      this.ctx = ctx;
      this.fetcher = ctx.fetcher();
    }

    void go() throws IOException, InterruptedException {
      readListings();
      if (!aborted) {
        readSitemap();
      }
      if (!aborted) {
        readDetails();
      }
      seen.removeAll(gone);
    }

    BoardReadResult result() {
      return new BoardReadResult(
          List.copyOf(ads),
          Set.copyOf(seen),
          Set.copyOf(gone),
          complete && !aborted,
          listingRequests,
          detailRequests,
          List.copyOf(warnings));
    }

    private void readListings() throws InterruptedException {
      for (String template : ctx.listingUrls()) {
        for (int page = 1; page <= ctx.maxListingPages(); page++) {
          BoardFetcher.Page p;
          listingRequests++;
          try {
            p = fetcher.get(template.replace("{page}", Integer.toString(page)));
          } catch (BoardFetchException e) {
            abort("listing " + template + " page " + page, e);
            return;
          } catch (IOException e) {
            warnings.add("listing " + template + " page " + page + " failed: " + e.getMessage());
            break;
          }
          if (p.status() == 404 || p.status() == 410) {
            break;
          }
          if (p.status() != 200) {
            warnings.add("listing " + template + " page " + page + ": HTTP " + p.status());
            break;
          }
          List<ListingItem> items = EasyPraceParser.parseListing(p.body());
          if (items.isEmpty()) {
            break;
          }
          boolean anyNew = false;
          for (ListingItem item : items) {
            if (item.labourOffice()) {
              continue;
            }
            if (!ctx.localityInArea().test(item.locality())) {
              continue;
            }
            seen.add(item.id());
            if (!ctx.knownIds().contains(item.id()) && !inArea.containsKey(item.id())) {
              inArea.put(item.id(), item);
              anyNew = true;
            }
          }
          if (page > 1 && !anyNew) {
            break;
          }
        }
      }
    }

    private void readSitemap() throws InterruptedException {
      listingRequests++;
      BoardFetcher.Page p;
      try {
        p = fetcher.get(SITEMAP_URL);
      } catch (BoardFetchException e) {
        abort("sitemap", e);
        return;
      } catch (IOException e) {
        warnings.add("sitemap failed: " + e.getMessage());
        return;
      }
      if (p.status() != 200) {
        warnings.add("sitemap: HTTP " + p.status());
        return;
      }
      if (p.body().length() > MAX_SITEMAP_CHARS) {
        warnings.add("sitemap larger than " + MAX_SITEMAP_CHARS + " characters, not used");
        return;
      }
      Set<String> live = EasyPraceParser.parseSitemap(p.body());
      if (live == null) {
        warnings.add("sitemap could not be parsed (truncated or no ads), not used");
        return;
      }
      for (String id : ctx.knownIds()) {
        if (live.contains(id)) {
          seen.add(id);
        }
      }
      complete = true;
    }

    private void readDetails() throws InterruptedException {
      int fetched = 0;
      for (ListingItem item : inArea.values()) {
        if (fetched >= ctx.maxDetails()) {
          break;
        }
        fetched++;
        detailRequests++;
        BoardFetcher.Page p;
        try {
          p = fetcher.get(item.url());
        } catch (BoardFetchException e) {
          abort("detail " + item.id(), e);
          return;
        } catch (IOException e) {
          warnings.add("detail " + item.id() + " failed: " + e.getMessage());
          continue;
        }
        if (p.status() == 404 || p.status() == 410) {
          gone.add(item.id());
          continue;
        }
        if (p.status() != 200) {
          warnings.add("detail " + item.id() + ": HTTP " + p.status());
          continue;
        }
        BoardAd ad = toAd(item, p.body());
        if (ad != null) {
          ads.add(ad);
        }
      }
    }

    private BoardAd toAd(ListingItem item, String html) {
      Detail d = EasyPraceParser.parseDetail(html);
      if (d == null) {
        warnings.add("detail " + item.id() + ": no JobPosting JSON-LD");
        return null;
      }
      String title = d.title().isEmpty() ? item.title() : d.title();
      if (title.isEmpty()) {
        warnings.add("detail " + item.id() + ": ad without a title");
        return null;
      }
      String employer = d.employer().isEmpty() ? item.employer() : d.employer();
      List<BoardLocation> locations = d.locations();
      if (locations.isEmpty()) {
        locations = List.of(new BoardLocation(item.locality(), null, null));
      }
      ObjectNode raw = MAPPER.createObjectNode();
      raw.set("jsonLd", d.jsonLd());
      ObjectNode listing = raw.putObject("listing");
      listing.put("title", item.title());
      listing.put("locality", item.locality());
      listing.put("employer", item.employer());
      listing.put("contract", item.contract());
      listing.put("wage", item.wage());
      return new BoardAd(
          item.id(),
          item.url(),
          title,
          employer.isEmpty() ? null : employer,
          null,
          d.description().isEmpty() ? null : d.description(),
          List.copyOf(locations),
          d.wageFrom(),
          d.wageTo(),
          d.wageUnit(),
          List.copyOf(d.employmentTypes()),
          d.postedAt(),
          d.validUntil(),
          raw);
    }

    private void abort(String what, BoardFetchException e) {
      aborted = true;
      warnings.add("stopped at " + what + ": " + e.getMessage());
    }
  }
}
