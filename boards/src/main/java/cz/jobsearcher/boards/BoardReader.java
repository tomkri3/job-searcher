package cz.jobsearcher.boards;

import java.io.IOException;

/**
 * Reads one job board. Implementations have a public no-argument constructor and are registered for
 * {@link java.util.ServiceLoader} in {@code META-INF/services/cz.jobsearcher.boards.BoardReader}.
 */
public interface BoardReader {

  /** The source code: "jenprace", "easyprace" or "dobraprace". */
  String sourceCode();

  /**
   * One run. A {@link BoardFetchException} ends the run early: return what was read, with
   * completeSweep false and a warning. A single ad that fails to fetch or parse is skipped with a
   * warning.
   */
  BoardReadResult read(BoardContext ctx) throws IOException, InterruptedException;
}
