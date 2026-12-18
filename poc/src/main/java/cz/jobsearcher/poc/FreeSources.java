package cz.jobsearcher.poc;

import cz.jobsearcher.sources.CompanyTokens;
import cz.jobsearcher.sources.DomainIndex;
import cz.jobsearcher.sources.DomainMatcher;
import cz.jobsearcher.sources.RegisterWebsites;
import cz.jobsearcher.websites.CandidateSource;
import cz.jobsearcher.websites.CompanyRef;
import cz.jobsearcher.websites.NameSimilarity;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Adapters from the {@code sources} module to the matcher's {@link CandidateSource} port. */
public final class FreeSources {
  private FreeSources() {}

  /** A source backed by a precomputed IČO to candidate-domains map. */
  public record MapSource(String name, Map<String, List<String>> byIco) implements CandidateSource {
    @Override
    public List<String> candidates(CompanyRef company) {
      return byIco.getOrDefault(company.ico(), List.of());
    }
  }

  public static CandidateSource nrpzs(Path csv) {
    try {
      return new MapSource("nrpzs", RegisterWebsites.loadNrpzs(csv));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Domain list file of one TLD: {@code <dir>/<tld>-domains.txt.gz}. */
  public static Path domainFile(Path dir, String tld) {
    return dir.resolve(tld + "-domains.txt.gz");
  }

  /**
   * One batch pass of the domain matcher over every company of the run, TLDs in preference order.
   */
  public static CandidateSource domainIndex(
      List<CompanyRef> companies, List<Path> domainFiles, List<String> tlds) {
    try {
      return domainIndex(companies, DomainIndex.loadAll(domainFiles).domains(), tlds);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  public static CandidateSource domainIndex(List<CompanyRef> companies, Iterable<String> domains) {
    return domainIndex(companies, domains, List.of("cz"));
  }

  public static CandidateSource domainIndex(
      List<CompanyRef> companies, Iterable<String> domains, List<String> tlds) {
    var tokens = new ArrayList<CompanyTokens>();
    for (CompanyRef c : companies) {
      List<String> t = NameSimilarity.distinctiveTokens(c);
      if (!t.isEmpty()) {
        tokens.add(new CompanyTokens(c.ico(), t));
      }
    }
    return new MapSource(
        "cz-domains",
        new DomainMatcher(
                DomainMatcher.DEFAULT_MAX_PER_COMPANY, DomainMatcher.DEFAULT_MAX_PER_TOKEN, tlds)
            .match(tokens, domains));
  }
}
