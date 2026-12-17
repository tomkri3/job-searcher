package cz.jobsearcher.poc;

import cz.jobsearcher.websites.SearchException;
import cz.jobsearcher.websites.SearchHit;
import cz.jobsearcher.websites.SearchProvider;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Hard cap on live search calls per run. The matcher consults its on-disk cache before calling the
 * provider, so only live calls reach this wrapper (cache hits are free). Once the budget is used up
 * every further call throws {@link BudgetExhaustedException} without touching the delegate; the
 * matcher treats that as a transient failure, so the result is not cached and a later run with
 * budget left can search again.
 */
public final class BudgetedSearchProvider implements SearchProvider {

  /** The budget is used up; no call was made. */
  public static final class BudgetExhaustedException extends SearchException {
    public BudgetExhaustedException(int budget, boolean circuitOpen) {
      super(
          circuitOpen
              ? "search stopped after repeated failures (scarce budget protected)"
              : "search budget of " + budget + " live queries used up");
    }
  }

  private final SearchProvider delegate;
  private final int budget;

  /** After this many failed live calls in a row, stop calling: something is broken. */
  static final int MAX_CONSECUTIVE_FAILURES = 3;

  private final AtomicInteger used = new AtomicInteger();
  private final AtomicInteger consecutiveFailures = new AtomicInteger();
  private final ThreadLocal<Boolean> skipped = ThreadLocal.withInitial(() -> false);

  public BudgetedSearchProvider(SearchProvider delegate, int budget) {
    this.delegate = delegate;
    this.budget = Math.max(0, budget);
  }

  @Override
  public String name() {
    return delegate.name();
  }

  @Override
  public List<SearchHit> search(String query) throws SearchException {
    if (consecutiveFailures.get() >= MAX_CONSECUTIVE_FAILURES) {
      skipped.set(true);
      throw new BudgetExhaustedException(budget, true);
    }
    int before = used.getAndUpdate(u -> u < budget ? u + 1 : u);
    if (before >= budget) {
      skipped.set(true);
      throw new BudgetExhaustedException(budget, false);
    }
    try {
      List<SearchHit> hits = delegate.search(query);
      consecutiveFailures.set(0);
      return hits;
    } catch (SearchException e) {
      consecutiveFailures.incrementAndGet();
      throw e;
    }
  }

  /** Live queries issued (including ones that failed). */
  public int used() {
    return Math.min(used.get(), budget);
  }

  public int budget() {
    return budget;
  }

  /** True if a search on the calling thread was refused since the last call; resets the flag. */
  public boolean consumeSkipped() {
    boolean s = skipped.get();
    skipped.set(false);
    return s;
  }
}
