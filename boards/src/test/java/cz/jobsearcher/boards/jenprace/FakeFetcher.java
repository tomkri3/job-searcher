package cz.jobsearcher.boards.jenprace;

import cz.jobsearcher.boards.BoardFetchException;
import cz.jobsearcher.boards.BoardFetcher;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Maps URLs to fixture files and statuses; records every request. */
final class FakeFetcher implements BoardFetcher {

  final List<String> requested = new ArrayList<>();
  private final Map<String, Page> pages = new HashMap<>();
  private final Map<String, BoardFetchException> failures = new HashMap<>();

  FakeFetcher fixture(String url, String file) {
    pages.put(url, new Page(200, load(file)));
    return this;
  }

  FakeFetcher status(String url, int status, String file) {
    pages.put(url, new Page(status, file == null ? "" : load(file)));
    return this;
  }

  FakeFetcher refuse(String url, String message) {
    failures.put(url, new BoardFetchException(message));
    return this;
  }

  @Override
  public Page get(String url) throws IOException, BoardFetchException {
    requested.add(url);
    BoardFetchException failure = failures.get(url);
    if (failure != null) {
      throw failure;
    }
    Page page = pages.get(url);
    if (page == null) {
      throw new IOException("no fixture for " + url);
    }
    return page;
  }

  static String load(String file) {
    try (var in = FakeFetcher.class.getResourceAsStream("/jenprace/" + file)) {
      if (in == null) {
        throw new IllegalArgumentException("missing fixture " + file);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
