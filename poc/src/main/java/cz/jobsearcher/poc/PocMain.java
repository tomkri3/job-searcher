package cz.jobsearcher.poc;

import cz.jobsearcher.companies.AresClient;
import cz.jobsearcher.companies.Company;
import cz.jobsearcher.companies.CompanyFilter;
import cz.jobsearcher.companies.CompanyListFile;
import cz.jobsearcher.companies.EmployeeBand;
import cz.jobsearcher.companies.ResDownloader;
import cz.jobsearcher.companies.ResReader;
import cz.jobsearcher.websites.BraveSearchProvider;
import cz.jobsearcher.websites.CandidateSource;
import cz.jobsearcher.websites.CompanyRef;
import cz.jobsearcher.websites.DnsChecker;
import cz.jobsearcher.websites.MatchCache;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** Entry point: {@code companies | sample | match | evaluate}. */
public final class PocMain {

  private PocMain() {}

  public static void main(String[] args) throws Exception {
    if (args.length == 0) {
      System.err.println(
          "Usage: PocMain <companies|sample|match|evaluate> [--config FILE] [--force]"
              + " [--sample|--all] [--limit N]");
      System.exit(2);
    }
    List<String> rest = new ArrayList<>(List.of(args));
    String command = rest.removeFirst();
    Path configFile = PocConfig.DEFAULT_FILE;
    int ci = rest.indexOf("--config");
    if (ci >= 0 && ci + 1 < rest.size()) {
      configFile = Path.of(rest.get(ci + 1));
      rest.remove(ci + 1);
      rest.remove(ci);
    }
    try {
      PocConfig cfg = PocConfig.load(configFile);
      switch (command) {
        case "companies" -> companies(cfg);
        case "sample" -> sample(cfg, rest.contains("--force"));
        case "match" -> match(cfg, rest);
        case "evaluate" -> evaluate(cfg, rest);
        case "sample-fresh" -> sampleFresh(cfg, rest);
        case "queue" -> queue(cfg, rest);
        case "project" -> project(cfg, rest);
        default -> {
          System.err.println("Unknown command: " + command);
          System.exit(2);
        }
      }
    } catch (IllegalStateException e) {
      System.err.println("ERROR: " + e.getMessage());
      System.exit(1);
    }
  }

  /** Live search queries allowed: 0 unless {@code --live-search-budget N} is given. */
  static int liveSearchBudget(List<String> opts) {
    return option(opts, "--live-search-budget").map(Integer::parseInt).orElse(0);
  }

  /** A search-hits file replaces live search, so a live budget makes no sense with it. */
  static void checkSearchOptions(List<String> opts) {
    if (opts.contains("--search-hits") && opts.contains("--live-search-budget")) {
      throw new IllegalStateException(
          "--search-hits (file-backed, no live calls) cannot be combined with --live-search-budget");
    }
  }

  static Optional<String> option(List<String> opts, String name) {
    int i = opts.indexOf(name);
    return i >= 0 && i + 1 < opts.size() ? Optional.of(opts.get(i + 1)) : Optional.empty();
  }

  static void companies(PocConfig cfg) throws Exception {
    Files.createDirectories(cfg.resCsv().getParent());
    new ResDownloader(Duration.ofDays(cfg.resMaxAgeDays())).download(cfg.resCsv());
    var filter =
        new CompanyFilter(
            cfg.districts(),
            Set.of(),
            cfg.municipalityNames(),
            cfg.minEmployees(),
            cfg.includeNotStated(),
            true);
    List<Company> list = ResReader.readAll(cfg.resCsv(), filter);
    CompanyListFile.write(cfg.companiesFile(), list);
    System.out.println("Companies: " + list.size() + " -> " + cfg.companiesFile());
    System.out.println("By employee band:");
    var byBand = new TreeMap<Integer, String>();
    var counts = new TreeMap<String, Long>();
    for (Company c : list) {
      EmployeeBand b = EmployeeBand.ofCode(c.katpoCode());
      byBand.put(b.min() * 10 + (b.isNotStated() ? 0 : 1), b.label());
      counts.merge(b.label(), 1L, Long::sum);
    }
    byBand.values().forEach(l -> System.out.printf("  %-28s %d%n", l, counts.get(l)));
    long natural = list.stream().filter(Company::naturalPerson).count();
    System.out.println(
        "Natural persons: " + natural + ", legal entities: " + (list.size() - natural));
  }

  static void sample(PocConfig cfg, boolean force) {
    SampleService.ensureWritable(cfg.sampleFile(), force);
    if (!Files.isRegularFile(cfg.companiesFile())) {
      throw new IllegalStateException("Run the 'companies' command first");
    }
    List<Company> all = CompanyListFile.read(cfg.companiesFile());
    List<Company> picked = SampleService.draw(all, cfg.sampleSize(), cfg.sampleSeed());
    System.out.println(
        "Sampled " + picked.size() + " of " + all.size() + " (seed " + cfg.sampleSeed() + ")");
    AresClient ares = cfg.aresEnrich() ? AresClient.withDefaults(cfg.aresCacheDir()) : null;
    List<SampleRow> rows = SampleService.enrich(picked, ares);
    SampleService.write(cfg.sampleFile(), cfg.labellingFile(), rows);
    System.out.println("Wrote " + cfg.sampleFile() + " and " + cfg.labellingFile());
    long natural = rows.stream().filter(SampleRow::naturalPerson).count();
    System.out.println(
        "Legal entities: " + (rows.size() - natural) + ", natural persons: " + natural);
    rows.stream()
        .collect(Collectors.groupingBy(SampleRow::band, TreeMap::new, Collectors.counting()))
        .forEach((b, n) -> System.out.printf("  %-28s %d%n", b, n));
    long inactive = rows.stream().filter(r -> "false".equals(r.aresActive())).count();
    long renamed =
        rows.stream()
            .filter(r -> !r.aresName().isBlank() && !r.aresName().equalsIgnoreCase(r.resName()))
            .count();
    System.out.println("ARES: inactive " + inactive + ", name differs from RES " + renamed);
  }

  static void match(PocConfig cfg, List<String> opts) throws Exception {
    checkSearchOptions(opts);
    boolean all = opts.contains("--all");
    int li = opts.indexOf("--limit");
    int limit =
        li >= 0 && li + 1 < opts.size() ? Integer.parseInt(opts.get(li + 1)) : Integer.MAX_VALUE;
    boolean noSearch = opts.contains("--no-search");
    if (!Files.isRegularFile(cfg.companiesFile())) {
      throw new IllegalStateException("Run the 'companies' command first");
    }
    Map<String, Company> companies =
        CompanyListFile.read(cfg.companiesFile()).stream()
            .collect(Collectors.toMap(Company::ico, Function.identity(), (x, y) -> x));
    List<CompanyRef> refs = new ArrayList<>();
    Optional<String> queueFile = option(opts, "--queue");
    if (queueFile.isPresent()) {
      for (SearchQueue.Entry e : SearchQueue.read(Path.of(queueFile.get()))) {
        Company c = companies.get(e.ico());
        refs.add(c != null ? CompanyRefs.of(c, e.name()) : new CompanyRef(e.ico(), e.name()));
      }
    } else if (all) {
      companies.values().forEach(c -> refs.add(CompanyRefs.of(c, c.name())));
    } else {
      Path sampleFile = option(opts, "--sample-file").map(Path::of).orElse(cfg.sampleFile());
      if (!Files.isRegularFile(sampleFile)) {
        throw new IllegalStateException("No sample " + sampleFile + "; run 'sample' first");
      }
      for (SampleRow r : SampleService.read(sampleFile)) {
        Company c = companies.get(r.ico());
        refs.add(
            c != null ? CompanyRefs.of(c, r.matchName()) : new CompanyRef(r.ico(), r.matchName()));
      }
    }
    if (refs.size() > limit) {
      refs.subList(limit, refs.size()).clear();
    }

    Optional<String> key = PocConfig.resolveApiKey(System.getenv(), Path.of(".env"));
    Path outDir = option(opts, "--out").map(Path::of).orElse(cfg.validationDir());
    BudgetedSearchProvider search = null;
    Optional<String> searchHits = option(opts, "--search-hits");
    if (noSearch) {
      System.out.println("Search: OFF (--no-search): no live queries and no search cache reads");
    } else if (searchHits.isPresent()) {
      var provider =
          new FileSearchProvider(
              Path.of(searchHits.get()),
              option(opts, "--search-provider-name").orElse(FileSearchProvider.DEFAULT_NAME));
      search = new BudgetedSearchProvider(provider, Integer.MAX_VALUE);
      System.out.println(
          "Search: FILE-BACKED ("
              + provider.name()
              + ") from "
              + searchHits.get()
              + ", "
              + provider.size()
              + " companies in file; NO live calls, no budget limit");
    } else if (key.isPresent()) {
      search =
          new BudgetedSearchProvider(
              new BraveSearchProvider(key.get(), cfg.braveBaseUrl()), liveSearchBudget(opts));
      System.out.println(
          "Search: ENABLED (Brave), budget "
              + search.budget()
              + " live queries; cache hits are free");
    } else {
      // no key: cached searches are still served, live ones are refused (budget 0)
      search = new BudgetedSearchProvider(new BraveSearchProvider("none", cfg.braveBaseUrl()), 0);
      System.out.println(
          "Search: NO BRAVE_API_KEY in environment or .env; cached searches only, no live queries");
    }
    if (search != null && searchHits.isEmpty() && search.budget() == 0) {
      System.out.println("Search budget is 0: cached searches only, no live queries");
    }
    System.out.println("Results go to " + outDir);

    // free candidate sources
    var sources = new ArrayList<CandidateSource>();
    if (Files.isRegularFile(cfg.nrpzsFile())) {
      CandidateSource nrpzs = FreeSources.nrpzs(cfg.nrpzsFile());
      sources.add(nrpzs);
      long hit = refs.stream().filter(r -> !nrpzs.candidates(r).isEmpty()).count();
      System.out.println("Source nrpzs: loaded, candidates for " + hit + " of " + refs.size());
    } else {
      System.out.println("Source nrpzs: file " + cfg.nrpzsFile() + " missing; running without it");
    }
    List<String> tlds =
        option(opts, "--tlds").map(v -> List.of(v.split(","))).orElse(cfg.domainTlds());
    List<Path> domainFiles =
        tlds.stream().map(t -> FreeSources.domainFile(cfg.domainsDir(), t)).toList();
    List<Path> missing = domainFiles.stream().filter(f -> !Files.isRegularFile(f)).toList();
    if (missing.isEmpty() && !domainFiles.isEmpty()) {
      CandidateSource dom = FreeSources.domainIndex(refs, domainFiles, tlds);
      sources.add(dom);
      long hit = refs.stream().filter(r -> !dom.candidates(r).isEmpty()).count();
      System.out.println(
          "Source cz-domains (" + tlds + "): loaded, candidates for " + hit + " of " + refs.size());
    } else {
      System.out.println("Source cz-domains: missing " + missing + "; running without it");
    }
    // a no-search run must not leave NOT_FOUND results in the shared result cache
    Path cacheDir =
        option(opts, "--cache")
            .map(Path::of)
            .orElse(
                noSearch
                    ? cfg.dataDir().resolve("match-cache-free")
                    : option(opts, "--search-hits").isPresent()
                        ? cfg.dataDir().resolve("match-cache-chrome")
                        : cfg.matchCacheDir());
    Predicate<CompanyRef> allowSearch =
        r -> {
          Company c = companies.get(r.ico());
          return c == null
              || CompanyRefs.searchEligible(
                  c, cfg.searchMinEmployees(), cfg.searchSkipNaturalPersons());
        };
    System.out.println(
        "Matching "
            + refs.size()
            + " companies, concurrency "
            + (queueFile.isPresent() ? 1 : cfg.matchConcurrency())
            + (queueFile.isPresent() ? " (queue order)" : ""));

    long start = System.nanoTime();
    List<ResultRow> rows;
    try (var client = MatchRunner.newClient()) {
      var runner =
          new MatchRunner(
              MatchRunner.crawlerFetchers(client, cfg.requestCapPerCompany()),
              search,
              new MatchCache(cacheDir),
              DnsChecker.system(),
              queueFile.isPresent() ? 1 : cfg.matchConcurrency(),
              queueFile.isPresent() ? (r -> true) : allowSearch,
              sources);
      rows = runner.run(refs);
    }
    long wall = (System.nanoTime() - start) / 1_000_000;

    Files.createDirectories(outDir);
    ResultsFile.write(outDir.resolve("results.csv"), outDir.resolve("results.jsonl"), rows);
    int live = search == null || searchHits.isPresent() ? 0 : search.used();
    int budget = search == null || searchHits.isPresent() ? 0 : search.budget();
    int skipped = (int) rows.stream().filter(ResultRow::searchSkippedBudget).count();
    ResultsFile.writeRun(
        outDir.resolve("run.json"),
        new RunInfo(wall, search != null && key.isPresent(), budget, live, rows.size(), skipped));

    System.out.println();
    System.out.println("Done in " + Report.formatDuration(wall));
    Map<String, Long> by =
        rows.stream()
            .collect(
                Collectors.groupingBy(
                    r -> r.result().status() + "/" + r.result().method(),
                    TreeMap::new,
                    Collectors.counting()));
    by.forEach((k, v) -> System.out.println("  " + k + ": " + v));
    System.out.println("Search skipped (budget): " + skipped);
    System.out.println(
        "Brave live queries used this run: "
            + live
            + " of "
            + budget
            + "; search cache hits recorded in results: "
            + rows.stream().mapToInt(r -> r.result().searchCacheHits()).sum());
    System.out.printf(
        "Average fetches per company: %.1f%n",
        rows.stream().mapToInt(r -> r.result().httpFetches()).average().orElse(0));
    System.out.println("Wrote results.csv, results.jsonl and run.json in " + outDir);
  }

  static void evaluate(PocConfig cfg, List<String> opts) {
    Path resultsDir = option(opts, "--results").map(Path::of).orElse(cfg.validationDir());
    Path out = option(opts, "--out").map(Path::of).orElse(cfg.reportFile());
    Path jsonl = resultsDir.resolve("results.jsonl");
    if (!Files.isRegularFile(jsonl)) {
      throw new IllegalStateException("No results in " + resultsDir + "; run 'match' first");
    }
    Path sampleFile = option(opts, "--sample-file").map(Path::of).orElse(cfg.sampleFile());
    Path truthFile =
        option(opts, "--truth")
            .map(Path::of)
            .orElse(
                option(opts, "--sample-file").isPresent()
                    ? sampleFile.resolveSibling("sample-for-labelling.csv")
                    : cfg.labellingFile());
    Map<String, Truth> truth = Truth.load(sampleFile, truthFile);
    Map<String, SampleRow> sample =
        Files.isRegularFile(sampleFile)
            ? SampleService.read(sampleFile).stream()
                .collect(Collectors.toMap(SampleRow::ico, Function.identity(), (a, b) -> a))
            : Map.of();
    int minEmp = option(opts, "--min-employees").map(Integer::parseInt).orElse(0);
    boolean legalOnly = opts.contains("--legal-entities-only");
    Predicate<Evaluator.Classified> subset =
        c -> c.minEmployees() >= minEmp && !(legalOnly && c.naturalPerson());
    var ev = Evaluator.evaluate(ResultsFile.read(jsonl), truth, sample).filter(subset);
    String md =
        Report.render(
            ev,
            ResultsFile.readRun(resultsDir.resolve("run.json")),
            cfg.searchMinEmployees(),
            cfg.searchSkipNaturalPersons());
    if (minEmp > 0 || legalOnly) {
      md =
          md.replaceFirst(
              "\n\n",
              "\n\nSubset: "
                  + (minEmp > 0 ? minEmp + "+ employees " : "")
                  + (legalOnly ? "legal entities only" : "")
                  + "\n\n");
    }
    Optional<String> compare = option(opts, "--compare");
    if (compare.isPresent()) {
      Path baseDir = Path.of(compare.get());
      var base =
          Evaluator.evaluate(ResultsFile.read(baseDir.resolve("results.jsonl")), truth, sample)
              .filter(subset);
      md += "\n" + Report.renderComparison(ev, base, resultsDir.toString(), baseDir.toString());
    }
    try {
      if (out.getParent() != null) {
        Files.createDirectories(out.getParent());
      }
      Files.writeString(out, md);
    } catch (java.io.IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
    System.out.println(md);
    System.out.println("Wrote " + out);
  }

  /** Counts 10+ employee legal entities and projects the searches needed. */
  static void project(PocConfig cfg, List<String> opts) {
    int minEmp = cfg.searchMinEmployees();
    List<Company> city = CompanyListFile.read(cfg.companiesFile());
    long cityCount =
        city.stream()
            .filter(c -> CompanyRefs.searchEligible(c, minEmp, cfg.searchSkipNaturalPersons()))
            .count();
    System.out.println(
        "Eligible (" + minEmp + "+ employees, legal entities), companies.jsonl: " + cityCount);
    Optional<String> districts = option(opts, "--districts");
    long regionCount = -1;
    if (districts.isPresent()) {
      var filter =
          new CompanyFilter(
              Set.of(districts.get().split(",")), Set.of(), Set.of(), minEmp, false, true);
      regionCount =
          ResReader.readAll(cfg.resCsv(), filter).stream()
              .filter(c -> CompanyRefs.searchEligible(c, minEmp, cfg.searchSkipNaturalPersons()))
              .count();
      System.out.println(
          "Eligible in districts " + districts.get() + " (RES re-filter): " + regionCount);
    }
    Path resultsDir = option(opts, "--results").map(Path::of).orElse(cfg.validationDir());
    Map<String, SampleRow> sample =
        SampleService.read(cfg.sampleFile()).stream()
            .collect(Collectors.toMap(SampleRow::ico, Function.identity(), (a, b) -> a));
    int eligible = 0;
    int need = 0;
    for (ResultRow r : ResultsFile.read(resultsDir.resolve("results.jsonl"))) {
      SampleRow sr = sample.get(r.result().ico());
      if (sr == null
          || Evaluator.minEmployees(sr.band()) < minEmp
          || (cfg.searchSkipNaturalPersons() && sr.naturalPerson())) {
        continue;
      }
      eligible++;
      if (r.result().status() != cz.jobsearcher.websites.MatchStatus.CONFIRMED) {
        need++;
      }
    }
    double share = eligible == 0 ? 0 : (double) need / eligible;
    System.out.printf(
        "Sample: %d of %d eligible companies not CONFIRMED by free methods (%.1f%%)%n",
        need, eligible, share * 100);
    System.out.printf("Projected searches, city: %.0f%n", cityCount * share);
    if (regionCount >= 0) {
      System.out.printf("Projected searches, region: %.0f%n", regionCount * share);
    }
  }

  /** Seeded random draw of search-eligible companies that are not in the original sample. */
  static void sampleFresh(PocConfig cfg, List<String> opts) {
    Path dir = option(opts, "--dir").map(Path::of).orElse(cfg.validationDir().resolve("fresh"));
    Path sampleFile = dir.resolve("sample.csv");
    Path labelFile = dir.resolve("sample-for-labelling.csv");
    SampleService.ensureWritable(sampleFile, opts.contains("--force"));
    long seed = option(opts, "--seed").map(Long::parseLong).orElse(20261218L);
    int size = option(opts, "--size").map(Integer::parseInt).orElse(115);
    Set<String> used =
        SampleService.read(cfg.sampleFile()).stream()
            .map(SampleRow::ico)
            .collect(Collectors.toSet());
    List<Company> pool =
        CompanyListFile.read(cfg.companiesFile()).stream()
            .filter(c -> !used.contains(c.ico()))
            .filter(c ->
                CompanyRefs.searchEligible(
                    c, cfg.searchMinEmployees(), cfg.searchSkipNaturalPersons()))
            .toList();
    List<Company> picked = SampleService.draw(pool, size, seed);
    System.out.println(
        "Fresh sample: " + picked.size() + " of " + pool.size() + " eligible (seed " + seed + ")");
    AresClient ares = cfg.aresEnrich() ? AresClient.withDefaults(cfg.aresCacheDir()) : null;
    List<SampleRow> rows = SampleService.enrich(picked, ares);
    SampleService.write(sampleFile, labelFile, rows);
    System.out.println("Wrote " + sampleFile + " and " + labelFile);
    rows.stream()
        .collect(Collectors.groupingBy(SampleRow::band, TreeMap::new, Collectors.counting()))
        .forEach((b, n) -> System.out.println("  " + b + ": " + n));
  }

  /** Builds the search queue from the original and fresh free-method results. */
  static void queue(PocConfig cfg, List<String> opts) {
    Path original = option(opts, "--original").map(Path::of).orElseThrow();
    Path fresh = option(opts, "--fresh").map(Path::of).orElseThrow();
    Path out =
        option(opts, "--out").map(Path::of).orElse(cfg.validationDir().resolve("search-queue.csv"));
    Map<String, Company> companies =
        CompanyListFile.read(cfg.companiesFile()).stream()
            .collect(Collectors.toMap(Company::ico, Function.identity(), (x, y) -> x));
    Set<String> eligible =
        companies.values().stream()
            .filter(c ->
                CompanyRefs.searchEligible(
                    c, cfg.searchMinEmployees(), cfg.searchSkipNaturalPersons()))
            .map(Company::ico)
            .collect(Collectors.toSet());
    var entries =
        SearchQueue.build(
            ResultsFile.read(original.resolve("results.jsonl")),
            ResultsFile.read(fresh.resolve("results.jsonl")),
            companies,
            eligible);
    SearchQueue.write(out, entries);
    int budget = liveSearchBudget(opts);
    System.out.println("Queue: " + entries.size() + " companies -> " + out);
    System.out.println("Inside a budget of " + budget + ": " + Math.min(budget, entries.size()));
  }
}
