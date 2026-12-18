package cz.jobsearcher.store;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** A small synthetic data directory (invented companies, no real data) for tests. */
public final class Fixtures {
  private Fixtures() {}

  private static void write(Path data, String rel, String content) throws IOException {
    Path p = data.resolve(rel);
    Files.createDirectories(p.getParent());
    Files.writeString(p, content, StandardCharsets.UTF_8);
  }

  private static final String COMPANY =
      "{\"ico\":\"%s\",\"name\":\"%s\",\"legalFormCode\":\"112\",\"legalFormLabel\":\"s.r.o.\","
          + "\"naturalPerson\":false,\"katpoCode\":\"120\",\"minEmployees\":20,"
          + "\"maxEmployees\":%s,\"nace\":\"62010\",\"districtCode\":\"CZ0001\","
          + "\"municipalityCode\":\"1\",\"municipalityName\":\"Town\",\"addressText\":\"Street 1\","
          + "\"postalCode\":\"10000\",\"ruianAddressCode\":\"5\"}\n";

  /** Writes the files the exporter reads, plus decoys that a bundle must never contain. */
  public static void write(Path data) throws IOException {
    write(
        data,
        "companies/companies.jsonl",
        COMPANY.formatted("00000001", "Acme Žluťoučký s.r.o.", "24")
            + COMPANY.formatted("00000002", "Beta a.s.", "null"));
    write(data, "ares-cache/00000001.json", "{\"ico\":\"00000001\",\"obchodniJmeno\":\"Acme\"}");
    write(data, "ares-cache/00000002.404", "");

    String oldResult =
        "{\"ico\":\"00000001\",\"name\":\"Acme\",\"website\":\"https://acme.example\","
            + "\"status\":\"CONFIRMED\",\"method\":\"SEARCH\",\"evidenceUrl\":null,"
            + "\"candidates\":[{\"domain\":\"acme.cz\",\"source\":\"DOMAIN_GUESS\","
            + "\"outcome\":\"DNS_FAIL\",\"finalUrl\":null,\"redirectedToDomain\":null,"
            + "\"evidenceUrl\":null,\"detail\":null}],\"httpFetches\":3,\"searches\":1,"
            + "\"searchCacheHits\":0,\"fallbackTldsTried\":false}";
    write(
        data,
        "validation/v1/results.jsonl",
        "{\"result\":"
            + oldResult
            + ",\"elapsedMs\":10,\"searchSkippedBudget\":false,\"error\":null}\n");
    write(data, "validation/v1/run.json", "{\"companies\":1}");
    String newResult =
        "{\"ico\":\"00000001\",\"name\":\"Acme\",\"website\":\"https://acme.example\","
            + "\"status\":\"CONFIRMED\",\"method\":\"SOURCE\",\"evidenceUrl\":\"https://acme.example/\","
            + "\"candidates\":[{\"domain\":\"acme.example\",\"source\":\"SOURCE\","
            + "\"outcome\":\"CONFIRMED\",\"finalUrl\":\"https://acme.example/\","
            + "\"redirectedToDomain\":null,\"evidenceUrl\":\"https://acme.example/\","
            + "\"detail\":\"ok\",\"evidenceType\":\"ICO\",\"sourceName\":\"cz-domains\"}],"
            + "\"httpFetches\":2,\"searches\":0,\"searchCacheHits\":0,\"fallbackTldsTried\":true,"
            + "\"matcherVersion\":3,\"evidenceType\":\"ICO\",\"sourceName\":\"cz-domains\"}";
    write(
        data,
        "validation/v2/results.jsonl",
        "{\"result\":"
            + newResult
            + ",\"elapsedMs\":5,\"searchSkippedBudget\":true,\"error\":null}\n"
            + "{\"result\":{\"ico\":\"00000002\",\"name\":\"Beta\",\"status\":\"NOT_FOUND\","
            + "\"method\":\"NONE\",\"candidates\":[],\"httpFetches\":0,\"searches\":0,"
            + "\"searchCacheHits\":0,\"fallbackTldsTried\":false},\"elapsedMs\":1}\n");
    // latest-per-company cache, pretty printed, ico only, extra unknown field
    write(
        data,
        "match-cache/results/00000001.json",
        "{\n  \"ico\" : \"00000001\",\n  \"name\" : \"Acme\",\n  \"status\" : \"UNVERIFIED\","
            + "\n  \"someFutureField\" : 7,\n  \"candidates\" : null\n}");

    write(
        data,
        "match-cache/search/brave/aaaa.json",
        "{\"provider\":\"brave\",\"query\":\"00000001 acme\",\"hits\":[{\"url\":\"https://x\","
            + "\"title\":\"Acme Žluťoučký\"}]}");
    write(
        data,
        "match-cache-eu/search/brave/cccc.json",
        "{\"provider\":\"brave\",\"query\":\"beta without ico\",\"hits\":[]}");

    write(
        data,
        "validation/sample.csv",
        "ico,res_name,ares_name,ares_active,legal_form,natural_person,band,address,true_website,"
            + "truth_status,truth_evidence_url,truth_notes\n"
            + "00000001,\"Acme, s.r.o.\",Acme,true,SRO,false,20 - 24,\"Street 1, Town\",,,,\n"
            + "00000002,Beta,Beta,true,AS,false,50 - 99,Street 2,,,,\n");
    String h = "ico,name,address,true_website,truth_status,truth_evidence_url,truth_notes\n";
    write(
        data,
        "validation/truth-part1.csv",
        h
            + "00000001,Acme,\"Street 1\",https://acme.example,found,https://acme.example/c,"
            + "\"note with \"\"quotes\"\"\nand newline\"\n"
            + "00000002,Beta,Street 2,https://beta.example,unsure,,\n");
    write(
        data,
        "validation/truth-part2.csv",
        h + "00000001,Acme,Street 1,,none,,later label loses\n");
    write(data, "validation/report-v1.md", "# Report v1\n");
    // files the exporter never reads: a bundle must not contain them
    write(data, "res/register.csv", "ico;name\n1;x\n");
    write(data, "domains/list.txt", "example.cz\n");
    write(data, "registers/r.json", "{}");
    write(data, "logs/crawler.log", "GET x\n");
    write(data, "validation/results.csv", "ico\n1\n");
    write(data, "validation/sample-for-labelling.csv", "ico\n1\n");
    write(data, "match-cache/notes.txt", "x");
  }

  /** Header of the job-source catalogue. */
  public static final String JOB_SOURCES_HEADER =
      "host,type,found_via,region_page_url,region_ad_count,robots_allows_listing,terms_url,"
          + "terms_verdict,terms_quote,machine_access,shows_employer_name,shows_ico,"
          + "original_or_aggregator,active,notes\n";

  /**
   * The second validation sample ("fresh"), its two runs and reports, the second search cache
   * (match-cache-chrome), two phase2 aggregator searches and the job-source catalogue, plus decoys
   * of these areas that a bundle must not carry. Invented data only. Call after {@link
   * #write(Path)}.
   */
  public static void writeExtra(Path data) throws IOException {
    String sampleHeader =
        "ico,res_name,ares_name,ares_active,legal_form,natural_person,band,address,true_website,"
            + "truth_status,truth_evidence_url,truth_notes\n";
    // 00000001 is in the original sample too: the sets must not collide
    write(
        data,
        "validation/fresh/sample.csv",
        sampleHeader
            + "00000001,Acme,Acme,true,SRO,false,20 - 24,Street 1,,,,\n"
            + "00012345,\"Zorbex Machines s.r.o.\",Zorbex Machines,true,SRO,false,50 - 99,"
            + "Zorbex Road 7,https://zorbex.example.cz,found,https://zorbex.example.cz/c,"
            + "labelled in the sample file\n"
            + "00067890,Quuxel,Quuxel,true,SRO,false,10 - 19,Quux Lane 3,,,,\n");
    String h = "ico,name,address,true_website,truth_status,truth_evidence_url,truth_notes\n";
    write(
        data,
        "validation/fresh/truth-part1.csv",
        h
            + "00000001,Acme,Street 1,https://acme.example | https://acme-shop.example.cz,found,"
            + "https://acme.example/c,two sites\n");
    write(
        data,
        "validation/fresh/truth-part2.csv",
        h + "00067890,Quuxel,Quux Lane 3,,none,,no website\n");
    String line =
        "{\"result\":{\"ico\":\"%s\",\"name\":\"%s\",\"website\":null,\"status\":\"%s\","
            + "\"method\":\"NONE\",\"candidates\":[{\"domain\":\"zorbex.example.cz\","
            + "\"source\":\"DOMAIN_GUESS\",\"outcome\":\"DNS_FAIL\"}],\"httpFetches\":1,"
            + "\"searches\":0,\"searchCacheHits\":0,\"fallbackTldsTried\":false,"
            + "\"matcherVersion\":4},\"elapsedMs\":3}\n";
    write(
        data,
        "validation/fresh/chrome/results.jsonl",
        line.formatted("00012345", "Zorbex", "NOT_FOUND")
            + line.formatted("00067890", "Quuxel", "NOT_FOUND"));
    write(data, "validation/fresh/chrome/run.json", "{\"companies\":2}");
    write(data, "validation/fresh/chrome/results.csv", "ico\n00012345\n");
    write(
        data,
        "validation/fresh/v4-free/results.jsonl",
        line.formatted("00012345", "Zorbex", "UNVERIFIED"));
    write(data, "validation/fresh/v4-free/run.json", "{\"companies\":1}");
    write(data, "validation/fresh/report-chrome.md", "# Fresh chrome report\n");
    write(data, "validation/fresh/report-v4-free.md", "# Fresh free report\n");
    // a run label of the original sample with the same name as a fresh one must stay separate
    write(
        data,
        "validation/v4-free/results.jsonl",
        line.formatted("00012345", "Zorbex", "CONFIRMED"));
    write(data, "validation/report-v4-free.md", "# Original free report\n");
    write(data, "validation/fresh/labeller-original-part1.csv", "ico\n1\n");
    write(data, "validation/fresh/sample-for-labelling.csv", "ico\n1\n");

    write(
        data,
        "match-cache-chrome/search/seznam-chrome/dddd.json",
        "{\"provider\":\"seznam-chrome\",\"query\":\"zorbex machines 00012345\","
            + "\"hits\":[{\"url\":\"https://zorbex.example.cz\",\"title\":\"Zorbex\"},"
            + "{\"url\":\"https://x.example.cz\",\"title\":\"X\"}]}");
    write(
        data,
        "match-cache-chrome/results/00012345.json",
        "{\"ico\":\"00012345\",\"name\":\"Zorbex\",\"status\":\"UNVERIFIED\","
            + "\"candidates\":[]}");

    // the query has a non-breaking space, a double space and diacritics: the cache key folds them
    write(
        data,
        "phase2/aggregator-search/01.json",
        "{\"query\":\"Zorbex  nab\u00eddky\u00a0pr\u00e1ce\",\"response\":{\"type\":\"search\","
            + "\"web\":{\"results\":[{\"url\":\"https://jobs.example.cz\",\"title\":\"Jobs\"},"
            + "{\"url\":\"https://work.example.cz\",\"title\":\"Work\"}]}}}");
    write(
        data,
        "phase2/aggregator-search/02.json",
        "{\"query\":\"zorbex vacancies\",\"response\":{\"type\":\"search\",\"web\":{\"results\":[{\"extra_snippets\":[\"bin\\u0000ary\\\\u0000\"]}]}}}");
    write(data, "phase2/aggregator-search/notes.txt", "not a search");
    write(data, "phase2/job-sources.md", "# decoy\n");
    write(
        data,
        "phase2/job-sources.csv",
        "\ufeff"
            + JOB_SOURCES_HEADER
            + "jobs.example.cz,job_board,known,https://jobs.example.cz/r,"
            + "\"1923 Zorbex Town (3675 region)\",yes,https://jobs.example.cz/terms,allowed,"
            + "\"quote, with comma\",html,yes,no,aggregator,yes,\"two\nlines\"\n"
            + "work.example.cz,aggregator,,,,,,,,,,,,,\n");
  }
}
