package cz.jobsearcher.websites;

import java.util.List;

/** Web search port: query to ordered result URLs and titles. */
public interface SearchProvider {
  /** Stable provider id, used in cache keys. */
  String name();

  List<SearchHit> search(String query) throws SearchException;
}
