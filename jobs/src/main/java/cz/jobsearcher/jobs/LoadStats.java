package cz.jobsearcher.jobs;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** What a load did: counters, rejected ads per constraint (portalId examples only). */
public final class LoadStats {
  public static final int EXAMPLES = 10;

  public long runId;
  public long adsSeen;
  public long adsNew;
  public long adsChanged;
  public long adsUnchanged;
  public long adsClosed;
  public long duplicatesInFile;
  public long loadMillis;

  /** Ads of the file outside the load scope (area scope: no workplace in the area). */
  public long adsOutOfScope;

  /** Employers inserted with data (RES or ARES). */
  public long employersAdded;

  /** Employers inserted as placeholders (no ARES hit), marked for enrichment. */
  public long employersPlaceholder;

  /** Placeholders filled from ARES in this load. */
  public long employersEnriched;

  /** ARES: IČOs looked up over the network, HTTP requests they took, failures, cache hits. */
  public long aresLookups;

  public long aresRequests;
  public long aresErrors;
  public long aresCacheHits;

  /** ARES: employers that had to wait (lookup cap reached or ARES down). */
  public long aresDeferred;

  public long adsWithoutEmployerIco;
  public long adsWithMalformedIco;
  public long adsEmployerNotInRes;
  public long fractionalWages;
  public final TreeSet<String> missingIcos = new TreeSet<>();
  public final List<String> missingIcoExamples = new ArrayList<>();
  public final List<String> malformedIcoExamples = new ArrayList<>();

  /** Rejected ads per constraint (or error class). */
  public final Map<String, Long> rejected = new LinkedHashMap<>();

  public final Map<String, List<String>> rejectedExamples = new LinkedHashMap<>();

  void reject(String constraint, String portalId) {
    rejected.merge(constraint, 1L, Long::sum);
    var ex = rejectedExamples.computeIfAbsent(constraint, k -> new ArrayList<>());
    if (ex.size() < EXAMPLES) {
      ex.add(portalId);
    }
  }

  public long rejectedTotal() {
    return rejected.values().stream().mapToLong(Long::longValue).sum();
  }
}
