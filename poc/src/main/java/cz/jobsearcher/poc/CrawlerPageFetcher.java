package cz.jobsearcher.poc;

import cz.jobsearcher.crawler.http.FetchFailedException;
import cz.jobsearcher.crawler.http.HttpResponse;
import cz.jobsearcher.crawler.http.HttpSession;
import cz.jobsearcher.crawler.http.RobotsDisallowedException;
import cz.jobsearcher.crawler.http.SourceBlockedException;
import cz.jobsearcher.websites.FetchResult;
import cz.jobsearcher.websites.PageFetcher;
import java.net.URI;

/** Adapts one polite {@link HttpSession} to the matcher's {@link PageFetcher} port. */
public final class CrawlerPageFetcher implements PageFetcher {
  private final HttpSession session;

  public CrawlerPageFetcher(HttpSession session) {
    this.session = session;
  }

  @Override
  public FetchResult fetch(String url) {
    try {
      HttpResponse r = session.get(URI.create(url));
      return new FetchResult.Page(
          r.status(), r.finalUri().toString(), r.header("Content-Type").orElse(null), r.text());
    } catch (SourceBlockedException e) {
      return new FetchResult.Blocked("blocked (HTTP " + e.status() + ") " + e.host());
    } catch (RobotsDisallowedException e) {
      return new FetchResult.Blocked("robots.txt disallows " + url);
    } catch (FetchFailedException e) {
      return new FetchResult.Failed(String.valueOf(e.getMessage()));
    } catch (RuntimeException e) {
      return new FetchResult.Failed(e.getClass().getSimpleName() + ": " + e.getMessage());
    }
  }
}
