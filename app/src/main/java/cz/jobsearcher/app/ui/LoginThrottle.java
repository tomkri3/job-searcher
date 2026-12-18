package cz.jobsearcher.app.ui;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** After {@value #MAX_FAILURES} failed logins from one address, logins are refused for a minute. */
@Component
public class LoginThrottle {
  static final int MAX_FAILURES = 5;
  static final Duration LOCK = Duration.ofMinutes(1);
  private static final int MAX_TRACKED = 10_000;

  private record State(int failures, Instant lockedUntil) {}

  private final Map<String, State> states = new ConcurrentHashMap<>();
  private final Clock clock;

  public LoginThrottle(Clock clock) {
    this.clock = clock;
  }

  public boolean isLocked(String address) {
    State s = states.get(address);
    return s != null && s.lockedUntil() != null && clock.instant().isBefore(s.lockedUntil());
  }

  public void recordFailure(String address) {
    if (states.size() > MAX_TRACKED) {
      states.clear();
    }
    Instant now = clock.instant();
    states.compute(
        address,
        (k, s) -> {
          int failures = s == null || expired(s, now) ? 1 : s.failures() + 1;
          return failures >= MAX_FAILURES
              ? new State(0, now.plus(LOCK))
              : new State(failures, null);
        });
  }

  public void reset(String address) {
    states.remove(address);
  }

  private static boolean expired(State s, Instant now) {
    return s.lockedUntil() != null && !now.isBefore(s.lockedUntil());
  }
}
