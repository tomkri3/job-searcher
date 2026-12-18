package cz.jobsearcher.poc;

import cz.jobsearcher.poc.Evaluator.Classified;
import cz.jobsearcher.websites.MatchStatus;
import java.util.List;

/** Headline metrics over a group of classified companies; unsure ones are excluded. */
public record Metrics(
    int total,
    int correct,
    int wrong,
    int missed,
    int trueNegative,
    int unsure,
    int truthHasSite,
    Rate confirmedMatchRate,
    Rate falseMatchConfirmed,
    Rate falseMatchUnverified,
    Rate coverage) {

  public static Metrics of(List<Classified> items) {
    int[] n = new int[Outcome.values().length];
    int hasSite = 0;
    int correctConfirmed = 0;
    int wrongConfirmed = 0;
    int confirmed = 0;
    int wrongUnverified = 0;
    int unverified = 0;
    for (Classified c : items) {
      n[c.outcome().ordinal()]++;
      if (c.outcome() == Outcome.UNSURE) {
        continue;
      }
      if (c.truth().status() == Truth.Status.FOUND) {
        hasSite++;
      }
      boolean isConfirmed = c.status() == MatchStatus.CONFIRMED;
      boolean isUnverified = c.status() == MatchStatus.UNVERIFIED;
      confirmed += isConfirmed ? 1 : 0;
      unverified += isUnverified ? 1 : 0;
      if (c.outcome() == Outcome.CORRECT && isConfirmed) {
        correctConfirmed++;
      }
      if (c.outcome() == Outcome.WRONG) {
        wrongConfirmed += isConfirmed ? 1 : 0;
        wrongUnverified += isUnverified ? 1 : 0;
      }
    }
    int correct = n[Outcome.CORRECT.ordinal()];
    return new Metrics(
        items.size(),
        correct,
        n[Outcome.WRONG.ordinal()],
        n[Outcome.MISSED.ordinal()],
        n[Outcome.TRUE_NEGATIVE.ordinal()],
        n[Outcome.UNSURE.ordinal()],
        hasSite,
        new Rate(correctConfirmed, hasSite),
        new Rate(wrongConfirmed, confirmed),
        new Rate(wrongUnverified, unverified),
        new Rate(correct, hasSite));
  }
}
