package cz.jobsearcher.boards;

/** The fetcher refuses further requests to a board in this run; see {@link BoardFetcher#get}. */
public class BoardFetchException extends Exception {

  public BoardFetchException(String message) {
    super(message);
  }

  public BoardFetchException(String message, Throwable cause) {
    super(message, cause);
  }
}
