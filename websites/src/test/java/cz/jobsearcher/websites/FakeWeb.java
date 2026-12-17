package cz.jobsearcher.websites;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Fake fetcher + DNS, keyed by exact URL. */
final class FakeWeb implements PageFetcher, DnsChecker {
  final Map<String, FetchResult> pages = new HashMap<>();
  final Set<String> dnsHosts = new HashSet<>();
  final List<String> fetched = new ArrayList<>();

  FakeWeb page(String url, String html) {
    return page(url, url, html);
  }

  FakeWeb page(String url, String finalUrl, String html) {
    pages.put(url, new FetchResult.Page(200, finalUrl, "text/html; charset=utf-8", html));
    dnsHosts.add(java.net.URI.create(url).getHost());
    return this;
  }

  @Override
  public FetchResult fetch(String url) {
    fetched.add(url);
    return pages.getOrDefault(url, new FetchResult.Failed("connection refused"));
  }

  @Override
  public boolean exists(String host) {
    return dnsHosts.contains(host);
  }
}
