package cz.jobsearcher.poc;

import static org.assertj.core.api.Assertions.assertThat;

import cz.jobsearcher.websites.CandidateAttempt;
import cz.jobsearcher.websites.CandidateOutcome;
import cz.jobsearcher.websites.MatchMethod;
import cz.jobsearcher.websites.MatchResult;
import cz.jobsearcher.websites.MatchStatus;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ResultsFileTest {
  @TempDir Path dir;

  @Test
  void roundTrip() {
    var r =
        new MatchResult(
            "00000001",
            "A, s.r.o.",
            "https://a.cz",
            MatchStatus.CONFIRMED,
            MatchMethod.SEARCH,
            "https://a.cz/kontakt",
            List.of(
                new CandidateAttempt(
                    "a.cz",
                    MatchMethod.SEARCH,
                    CandidateOutcome.CONFIRMED,
                    "https://b.cz/",
                    "b.cz",
                    null,
                    null)),
            5,
            1,
            0,
            false);
    var rows = List.of(new ResultRow(r, 12, true, null));
    ResultsFile.write(dir.resolve("r.csv"), dir.resolve("r.jsonl"), rows);
    assertThat(ResultsFile.read(dir.resolve("r.jsonl"))).isEqualTo(rows);
    var run = new RunInfo(1000, true, 60, 3, 1, 0);
    ResultsFile.writeRun(dir.resolve("run.json"), run);
    assertThat(ResultsFile.readRun(dir.resolve("run.json"))).isEqualTo(run);
  }

  @Test
  void readsOlderFilesWithoutMatcherVersion() throws Exception {
    java.nio.file.Files.writeString(
        dir.resolve("old.jsonl"),
        "{\"result\":{\"ico\":\"1\",\"name\":\"A\",\"website\":null,\"status\":\"NOT_FOUND\","
            + "\"method\":\"NONE\",\"evidenceUrl\":null,\"candidates\":[],\"httpFetches\":1,"
            + "\"searches\":0,\"searchCacheHits\":0,\"fallbackTldsTried\":false},"
            + "\"elapsedMs\":5,\"searchSkippedBudget\":false,\"error\":null}\n");
    assertThat(ResultsFile.read(dir.resolve("old.jsonl"))).hasSize(1);
  }
}
