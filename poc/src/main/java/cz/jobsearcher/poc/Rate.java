package cz.jobsearcher.poc;

import java.util.Locale;
import java.util.OptionalDouble;

/** A ratio that stays well defined when the denominator is zero. */
public record Rate(int numerator, int denominator) {

  public OptionalDouble value() {
    return denominator == 0
        ? OptionalDouble.empty()
        : OptionalDouble.of((double) numerator / denominator);
  }

  @Override
  public String toString() {
    return value().isEmpty()
        ? "n/a (0 in denominator)"
        : String.format(
            Locale.ROOT, "%d/%d (%.1f%%)", numerator, denominator, value().getAsDouble() * 100);
  }
}
