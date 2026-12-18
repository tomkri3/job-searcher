package cz.jobsearcher.sources;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Matches many companies against a large domain list in one pass (Aho-Corasick over the domain
 * labels). Candidates are ranked: label equals a token (or all tokens joined) first, then label
 * starts or ends with a token, then label contains a token. Tokens shorter than {@value
 * #MIN_PARTIAL_LENGTH} characters only match on equality; the joined form only matches on equality.
 * Each token keeps at most {@code maxPerToken} best domains so that common tokens cannot flood the
 * results.
 */
public final class DomainMatcher {

  /** Tokens shorter than this only match a whole label. */
  public static final int MIN_PARTIAL_LENGTH = 5;

  private static final int ALPHABET = 36;
  private static final int TLD_STEP = 8;

  private final int maxPerCompany;
  private final int maxPerToken;
  private final List<String> tlds;

  /** Default candidates per company: each one costs page fetches and adds false-match risk. */
  public static final int DEFAULT_MAX_PER_COMPANY = 5;

  /** Default cap of domains kept per token. */
  public static final int DEFAULT_MAX_PER_TOKEN = 50;

  public DomainMatcher() {
    this(DEFAULT_MAX_PER_COMPANY, DEFAULT_MAX_PER_TOKEN);
  }

  public DomainMatcher(int maxPerCompany, int maxPerToken) {
    this(maxPerCompany, maxPerToken, List.of("cz"));
  }

  /**
   * @param tlds accepted top-level domains in order of preference (without dot): an earlier TLD
   *     ranks above a later one when the match is otherwise equal.
   */
  public DomainMatcher(int maxPerCompany, int maxPerToken, List<String> tlds) {
    if (tlds.isEmpty() || tlds.size() > TLD_STEP) {
      throw new IllegalArgumentException("1.." + TLD_STEP + " TLDs required");
    }
    this.tlds = List.copyOf(tlds);
    if (maxPerCompany < 1 || maxPerToken < 1) {
      throw new IllegalArgumentException("limits must be positive");
    }
    this.maxPerCompany = maxPerCompany;
    this.maxPerToken = maxPerToken;
  }

  /** Returns up to {@code maxPerCompany} ranked candidate domains per IČO (only non-empty). */
  public Map<String, List<String>> match(
      Collection<CompanyTokens> companies, Iterable<String> domains) {
    List<Pattern> patterns = new ArrayList<>();
    Map<String, Pattern> byText = new HashMap<>();
    List<String> icos = new ArrayList<>();
    List<List<Pattern>> owned = new ArrayList<>();
    for (CompanyTokens c : companies) {
      int idx = icos.size();
      icos.add(c.ico());
      List<Pattern> mine = new ArrayList<>();
      owned.add(mine);
      List<String> valid = new ArrayList<>();
      for (String t : c.tokens()) {
        if (t != null && t.length() >= 2 && t.chars().allMatch(DomainMatcher::isLabelChar)) {
          valid.add(t);
          register(byText, patterns, mine, t, t.length() < MIN_PARTIAL_LENGTH);
        }
      }
      if (valid.size() > 1) {
        register(byText, patterns, mine, String.join("", valid), true);
      }
    }
    if (patterns.isEmpty()) {
      return Map.of();
    }
    Automaton automaton = new Automaton(patterns);
    for (String domain : domains) {
      scan(automaton, patterns, domain);
    }

    Map<String, List<String>> result = new LinkedHashMap<>();
    for (int i = 0; i < icos.size(); i++) {
      List<Ranked> all = new ArrayList<>();
      for (Pattern p : owned.get(i)) {
        for (Hit h : p.hits) {
          all.add(new Ranked(h, p.text.length()));
        }
      }
      all.sort(
          Comparator.comparingInt((Ranked r) -> r.hit.rank)
              .thenComparing(Comparator.comparingInt((Ranked r) -> r.tokenLength).reversed())
              .thenComparingInt(r -> r.hit.labelLength)
              .thenComparing(r -> r.hit.domain));
      List<String> out = new ArrayList<>();
      for (Ranked r : all) {
        if (!out.contains(r.hit.domain)) {
          out.add(r.hit.domain);
          if (out.size() >= maxPerCompany) {
            break;
          }
        }
      }
      if (!out.isEmpty()) {
        result.merge(
            icos.get(i),
            out,
            (a, b) -> {
              List<String> merged = new ArrayList<>(a);
              b.stream().filter(d -> !merged.contains(d)).forEach(merged::add);
              return merged.subList(0, Math.min(maxPerCompany, merged.size()));
            });
      }
    }
    return result;
  }

  private void register(
      Map<String, Pattern> byText,
      List<Pattern> patterns,
      List<Pattern> mine,
      String text,
      boolean equalityOnly) {
    Pattern p = byText.get(text);
    if (p == null) {
      p = new Pattern(text, equalityOnly, maxPerToken);
      byText.put(text, p);
      patterns.add(p);
    } else if (!equalityOnly) {
      p.equalityOnly = false;
    }
    if (!mine.contains(p)) {
      mine.add(p);
    }
  }

  private static boolean isLabelChar(int c) {
    return (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9');
  }

  private static int code(char c) {
    if (c >= 'a' && c <= 'z') {
      return c - 'a';
    }
    if (c >= '0' && c <= '9') {
      return 26 + (c - '0');
    }
    return -1;
  }

  private void scan(Automaton a, List<Pattern> patterns, String domain) {
    int tldIndex = -1;
    String label = null;
    for (int t = 0; t < tlds.size(); t++) {
      String suffix = "." + tlds.get(t);
      if (domain.endsWith(suffix)) {
        tldIndex = t;
        label = domain.substring(0, domain.length() - suffix.length());
        break;
      }
    }
    if (label == null || label.isEmpty() || label.indexOf('.') >= 0 || label.startsWith("xn--")) {
      return;
    }
    // Hyphens are ignored so that "alba-terrena" behaves like "albaterrena".
    StringBuilder sb = new StringBuilder(label.length());
    for (int i = 0; i < label.length(); i++) {
      if (label.charAt(i) != '-') {
        sb.append(label.charAt(i));
      }
    }
    int len = sb.length();
    int state = 0;
    for (int i = 0; i < len; i++) {
      int c = code(sb.charAt(i));
      if (c < 0) {
        state = 0;
        continue;
      }
      state = a.next[state * ALPHABET + c];
      for (int node = a.pattern[state] >= 0 ? state : a.dict[state];
          node > 0;
          node = a.dict[node]) {
        Pattern p = patterns.get(a.pattern[node]);
        int plen = p.text.length();
        int start = i - plen + 1;
        boolean atStart = start == 0;
        boolean atEnd = i == len - 1;
        int rank;
        if (atStart && atEnd) {
          rank = 0;
        } else if (p.equalityOnly) {
          continue;
        } else if (atStart || atEnd) {
          rank = 1;
        } else {
          rank = 2;
        }
        p.offer(new Hit(rank * TLD_STEP + tldIndex, len, domain));
      }
    }
  }

  private record Hit(int rank, int labelLength, String domain) {}

  private record Ranked(Hit hit, int tokenLength) {}

  private static final Comparator<Hit> WORST_FIRST =
      Comparator.comparingInt(Hit::rank)
          .thenComparingInt(Hit::labelLength)
          .thenComparing(Hit::domain)
          .reversed();

  private static final class Pattern {
    final String text;
    boolean equalityOnly;
    final int cap;
    final PriorityQueue<Hit> hits = new PriorityQueue<>(WORST_FIRST);

    Pattern(String text, boolean equalityOnly, int cap) {
      this.text = text;
      this.equalityOnly = equalityOnly;
      this.cap = cap;
    }

    void offer(Hit h) {
      if (hits.size() < cap) {
        hits.add(h);
      } else if (WORST_FIRST.compare(h, hits.peek()) < 0) {
        // h is better than the current worst (worst sorts first)
        hits.poll();
        hits.add(h);
      }
    }
  }

  /** Full DFA with dictionary-suffix links. Node 0 is the root. */
  private static final class Automaton {
    final int[] next;
    final int[] pattern;
    final int[] dict;

    Automaton(List<Pattern> patterns) {
      List<int[]> rows = new ArrayList<>();
      rows.add(newRow());
      List<Integer> patternAt = new ArrayList<>();
      patternAt.add(-1);
      for (int pi = 0; pi < patterns.size(); pi++) {
        int node = 0;
        for (char ch : patterns.get(pi).text.toCharArray()) {
          int c = code(ch);
          int child = rows.get(node)[c];
          if (child < 0) {
            child = rows.size();
            rows.add(newRow());
            patternAt.add(-1);
            rows.get(node)[c] = child;
          }
          node = child;
        }
        patternAt.set(node, pi);
      }
      int n = rows.size();
      next = new int[n * ALPHABET];
      pattern = new int[n];
      dict = new int[n];
      int[] fail = new int[n];
      for (int i = 0; i < n; i++) {
        pattern[i] = patternAt.get(i);
      }
      ArrayDeque<Integer> queue = new ArrayDeque<>();
      for (int c = 0; c < ALPHABET; c++) {
        int child = rows.get(0)[c];
        if (child < 0) {
          next[c] = 0;
        } else {
          next[c] = child;
          fail[child] = 0;
          queue.add(child);
        }
      }
      while (!queue.isEmpty()) {
        int u = queue.poll();
        dict[u] = pattern[fail[u]] >= 0 ? fail[u] : dict[fail[u]];
        for (int c = 0; c < ALPHABET; c++) {
          int child = rows.get(u)[c];
          if (child < 0) {
            next[u * ALPHABET + c] = next[fail[u] * ALPHABET + c];
          } else {
            next[u * ALPHABET + c] = child;
            fail[child] = next[fail[u] * ALPHABET + c];
            queue.add(child);
          }
        }
      }
    }

    private static int[] newRow() {
      int[] r = new int[ALPHABET];
      java.util.Arrays.fill(r, -1);
      return r;
    }
  }
}
