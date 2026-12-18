package cz.jobsearcher.jobs;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Builds the validation metrics (a nested map) and renders them as Markdown. */
public final class ModelReport {
  private static final String EMAIL = "[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}";
  private static final int EX = 10;
  private static final String AREA = "id in (select id from area_ad)";

  private final Connection c;
  private final LoadStats stats;
  private final LanguageMatch language;
  private final Map<String, Object> m = new LinkedHashMap<>();

  public ModelReport(Connection c, LoadStats stats, LanguageMatch language) {
    this.c = c;
    this.stats = stats;
    this.language = language;
  }

  public Map<String, Object> build() throws SQLException {
    update(
        "create temp table area_ad as select distinct ad_id as id from job_ad_location"
            + " where in_area");
    update("create unique index on area_ad (id)");
    update(
        "create temp table ad_fp as select a.id as ad_id, coalesce(string_agg(concat_ws('~',"
            + " l.municipality_code, l.district_code, l.region_code, l.ruian_address_code,"
            + " l.address_text, l.postal_code), '|' order by l.ord), '') as fp from job_ad a"
            + " left join job_ad_location l on l.ad_id = a.id group by a.id");
    update("create unique index on ad_fp (ad_id)");
    update("analyze");
    m.put("overview", overview());
    m.put("1 constraint failures", constraints());
    m.put("2 fill rates", fill());
    m.put("3 location", location());
    m.put("4 wages", wages());
    m.put("5 employer ICO", employers());
    m.put("6 jobs vs ads", jobs());
    m.put("7 dates", dates());
    m.put("8 free text", text());
    m.put("9 privacy residuals", privacy());
    m.put("10 preferred language", preferredLanguage());
    m.put("11 load cost", cost());
    return m;
  }

  // ---------------------------------------------------------------- sections

  private Map<String, Object> overview() throws SQLException {
    var o = new LinkedHashMap<String, Object>();
    o.put("ads_in_file_seen", stats.adsSeen);
    o.put("ads_loaded_new", stats.adsNew);
    o.put("ads_changed", stats.adsChanged);
    o.put("ads_rejected_total", stats.rejectedTotal());
    o.put("duplicate_portalIds_in_file", stats.duplicatesInFile);
    o.put("job_ad_rows", one("select count(*) from job_ad"));
    o.put("area_ads (at least one workplace in area)", one("select count(*) from area_ad"));
    o.put("job_rows", one("select count(*) from job"));
    o.put("job_ad_location_rows", one("select count(*) from job_ad_location"));
    o.put(
        "source_last_modified",
        oneObject("select source_last_modified from crawl_run order by id desc limit 1"));
    return o;
  }

  private Map<String, Object> constraints() {
    var out = new LinkedHashMap<String, Object>();
    out.put(
        "note",
        "Ads rejected by the database (no coercion), under the FIRST violated constraint; an ad"
            + " is rejected as a whole. Examples are portalIds.");
    List<Map<String, Object>> rows = new ArrayList<>();
    stats.rejected.forEach((k, v) ->
        rows.add(
            row(
                "constraint",
                k,
                "ads_rejected",
                v,
                "example_portalIds",
                String.join(", ", stats.rejectedExamples.get(k)))));
    out.put("rejected", rows);
    return out;
  }

  private Map<String, Object> fill() throws SQLException {
    var out = new LinkedHashMap<String, Object>();
    out.put(
        "note",
        "filled = not null and not blank. job_ad_location rows are counted for all ads and for"
            + " area ads (all rows of area ads).");
    out.put("job_ad", fillTable("job_ad", "id in (select id from area_ad)"));
    out.put("job_ad_location", fillTable("job_ad_location", "ad_id in (select id from area_ad)"));
    out.put(
        "ads_without_any_job_ad_location_row_by_kind",
        rows(
            "select a.location_kind, count(*) as ads, count(*) filter (where a.id in"
                + " (select id from area_ad)) as area_ads from job_ad a where not exists"
                + " (select 1 from job_ad_location l where l.ad_id = a.id) group by 1"
                + " order by 2 desc"));
    return out;
  }

  private List<Map<String, Object>> fillTable(String table, String areaCond) throws SQLException {
    List<String> cols = new ArrayList<>();
    try (Statement st = c.createStatement();
        ResultSet rs =
            st.executeQuery(
                "select column_name from information_schema.columns where table_name = '"
                    + table
                    + "' and table_schema = 'public' order by ordinal_position")) {
      while (rs.next()) {
        cols.add(rs.getString(1));
      }
    }
    var out = new ArrayList<Map<String, Object>>();
    long all = one("select count(*) from " + table);
    long area = one("select count(*) from " + table + " where " + areaCond);
    for (String col : cols) {
      String expr = "count(nullif(btrim(" + col + "::text), ''))";
      long f = one("select " + expr + " from " + table);
      long fa = one("select " + expr + " from " + table + " where " + areaCond);
      out.add(
          row(
              "column",
              col,
              "filled_all",
              f,
              "of_all",
              all,
              "pct_all",
              pct(f, all),
              "filled_area",
              fa,
              "of_area",
              area,
              "pct_area",
              pct(fa, area)));
    }
    return out;
  }

  private Map<String, Object> location() throws SQLException {
    var out = new LinkedHashMap<String, Object>();
    out.put(
        "location_kind",
        rows(
            "select coalesce(location_kind, '(null)') as kind, count(*) as ads,"
                + " count(*) filter (where "
                + AREA
                + ") as area_ads from job_ad group by 1 order by 2 desc"));
    out.put(
        "workplaces_per_ad",
        rows(
            "select n as workplaces, count(*) as ads from (select a.id, count(l.ad_id) as n from"
                + " job_ad a left join job_ad_location l on l.ad_id = a.id group by a.id) t"
                + " group by 1 order by 1 limit 30"));
    out.put(
        "ads_with_more_than_one_workplace",
        one(
            "select count(*) from (select ad_id from job_ad_location group by 1 having count(*)"
                + " > 1) t"));
    out.put(
        "max_workplaces_in_one_ad",
        one("select max(n) from (select count(*) n from job_ad_location group by ad_id) t"));
    out.put(
        "portalIds_with_most_workplaces",
        examples(
            "select a.source_ad_id from job_ad a join (select ad_id, count(*) n from"
                + " job_ad_location group by 1 order by 2 desc limit 5) t on t.ad_id = a.id"
                + " order by t.n desc"));
    out.put(
        "area_ads_by_municipality_code",
        rows(
            "select l.municipality_code as municipality, (select min(municipality_name) from"
                + " company co where co.municipality_code = l.municipality_code) as"
                + " name_if_known, count(distinct l.ad_id) as ads from job_ad_location l"
                + " where l.in_area group by 1 order by 3 desc"));
    out.put(
        "area_ads_touching_several_area_municipalities",
        one(
            "select count(*) from (select ad_id from job_ad_location where in_area group by 1"
                + " having count(distinct municipality_code) > 1) t"));
    out.put(
        "area_ads_that_also_list_workplaces_outside_area",
        one(
            "select count(distinct ad_id) from job_ad_location where ad_id in (select id from"
                + " area_ad) and not in_area"));
    out.put(
        "workplace_rows_with_address_but_no_municipality",
        one(
            "select count(*) from job_ad_location where municipality_code is null and"
                + " (address_text is not null or ruian_address_code is not null)"));
    return out;
  }

  private Map<String, Object> wages() throws SQLException {
    var out = new LinkedHashMap<String, Object>();
    out.put(
        "wage_unit",
        rows(
            "select coalesce(wage_unit, '(null)') as unit, count(*) as ads, count(*) filter"
                + " (where "
                + AREA
                + ") as area_ads from job_ad group by 1 order by 2 desc"));
    out.put(
        "wage_to_lt_wage_from_rejected_by_job_ad_wage_range",
        stats.rejected.getOrDefault("job_ad_wage_range", 0L));
    out.put(
        "stats_per_unit",
        rows(
            "select wage_unit as unit, count(*) as ads, min(wage_from) as from_min,"
                + " percentile_cont(0.5) within group (order by wage_from) as from_median,"
                + " max(wage_from) as from_max, count(wage_to) as with_wage_to, min(wage_to) as"
                + " to_min, percentile_cont(0.5) within group (order by wage_to) as to_median,"
                + " max(wage_to) as to_max from job_ad where wage_unit is not null group by 1"));
    out.put(
        "stats_per_unit_area_ads",
        rows(
            "select wage_unit as unit, count(*) as ads, min(wage_from) as from_min,"
                + " percentile_cont(0.5) within group (order by wage_from) as from_median,"
                + " max(wage_from) as from_max from job_ad where wage_unit is not null and "
                + AREA
                + " group by 1"));
    out.put(
        "bogus_candidates",
        List.of(
            bogus("monthly wage_from < 1000", "wage_unit = 'month' and wage_from < 1000"),
            bogus("monthly wage_from = 0", "wage_unit = 'month' and wage_from = 0"),
            bogus("monthly wage_from > 300000", "wage_unit = 'month' and wage_from > 300000"),
            bogus("monthly wage_to > 500000", "wage_unit = 'month' and wage_to > 500000"),
            bogus("hourly wage_from > 2000", "wage_unit = 'hour' and wage_from > 2000"),
            bogus("hourly wage_from < 50", "wage_unit = 'hour' and wage_from < 50"),
            bogus("hourly wage_to > 2000", "wage_unit = 'hour' and wage_to > 2000"),
            bogus("wage_to = wage_from", "wage_to = wage_from"),
            bogus("wage_to more than 3x wage_from", "wage_to > 3 * wage_from and wage_from > 0")));
    out.put("ads_with_fractional_wages", stats.fractionalWages);
    return out;
  }

  private Map<String, Object> bogus(String label, String cond) throws SQLException {
    return row(
        "check",
        label,
        "ads",
        one("select count(*) from job_ad where " + cond),
        "area_ads",
        one("select count(*) from job_ad where " + cond + " and " + AREA),
        "example_portalIds",
        examples("select source_ad_id from job_ad where " + cond + " limit " + EX));
  }

  private Map<String, Object> employers() throws SQLException {
    var out = new LinkedHashMap<String, Object>();
    out.put("ads_without_employer_ico (null)", stats.adsWithoutEmployerIco);
    out.put(
        "employer_ico_not_8_digits_in_file",
        stats.adsWithMalformedIco + " ads; examples " + stats.malformedIcoExamples);
    out.put(
        "ads_whose_employer_ico_is_not_in_RES_nor_area_list",
        stats.adsEmployerNotInRes
            + " ads, "
            + stats.missingIcos.size()
            + " distinct IČOs; example portalIds "
            + stats.missingIcoExamples);
    out.put("employers_added_from_RES_as_job_ad_employer", stats.employersAdded);
    out.put(
        "company_rows_by_origin",
        rows("select origin, count(*) as companies from company group by 1 order by 1"));
    out.put(
        "area_ads_employers",
        rows(
            "select coalesce(co.origin, '(no company row)') as origin, count(distinct"
                + " a.employer_ico) as distinct_employers, count(*) as area_ads from job_ad a"
                + " left join company co on co.ico = a.employer_ico where a."
                + AREA
                + " group by 1 order by 3 desc"));
    out.put(
        "all_ads_employers",
        rows(
            "select coalesce(co.origin, '(no company row)') as origin, count(distinct"
                + " a.employer_ico) as distinct_employers, count(*) as ads from job_ad a"
                + " left join company co on co.ico = a.employer_ico group by 1 order by 3 desc"));
    out.put(
        "ad_employer_name_differs_from_company_name",
        one(
            "select count(*) from job_ad a join company co on co.ico = a.employer_ico where"
                + " lower(btrim(a.employer_name)) <> lower(btrim(co.name))"));
    return out;
  }

  private Map<String, Object> jobs() throws SQLException {
    var out = new LinkedHashMap<String, Object>();
    out.put("jobs", one("select count(*) from job"));
    out.put("ads", one("select count(*) from job_ad"));
    out.put(
        "area_jobs (jobs with an area ad)",
        one("select count(distinct job_id) from job_ad where " + AREA));
    out.put("area_ads", one("select count(*) from area_ad"));
    out.put(
        "jobs_with_more_than_one_ad",
        one("select count(*) from (select job_id from job_ad group by 1 having count(*) > 1) t"));
    out.put(
        "ads_per_job",
        rows(
            "select n as ads_in_job, count(*) as jobs from (select count(*) n from job_ad group"
                + " by job_id) t group by 1 order by 1 limit 25"));
    String grp =
        "select j.merge_key, count(*) as ads, max(a.employer_name) as employer_name,"
            + " count(distinct f.fp) as distinct_workplace_sets, count(distinct a.places_count)"
            + " as distinct_places, count(distinct md5(coalesce(a.description,''))) as"
            + " distinct_descriptions, count(distinct a.wage_from) as distinct_wage_from,"
            + " bool_or(a.id in (select id from area_ad)) as in_area from job j join job_ad a on"
            + " a.job_id = j.id join ad_fp f on f.ad_id = a.id group by j.id, j.merge_key";
    out.put(
        "largest_groups",
        rows("select * from (" + grp + ") g order by ads desc, merge_key limit 15"));
    out.put(
        "largest_groups_in_area",
        rows("select * from (" + grp + ") g where in_area order by ads desc, merge_key limit 10"));
    String cls =
        "select case when distinct_workplace_sets = 1 and distinct_places = 1 and"
            + " distinct_descriptions = 1 and distinct_wage_from = 1 then 'A same workplace,"
            + " places, description and wage (true duplicates)' when distinct_workplace_sets > 1"
            + " then 'B different workplace sets' when distinct_places > 1 then 'C same"
            + " workplaces, different number of places' when distinct_descriptions > 1 then 'D"
            + " same workplaces and places, different description' else 'E same workplaces,"
            + " places and description, different wage' end as category, ads, in_area from ("
            + grp
            + ") g where ads > 1";
    out.put(
        "same_key_groups_classified",
        rows(
            "select category, count(*) as groups, sum(ads) as ads, count(*) filter (where"
                + " in_area) as area_groups from ("
                + cls
                + ") x group by 1 order by 1"));
    out.put("example_portalIds_per_category", categoryExamples(grp));
    return out;
  }

  private List<Map<String, Object>> categoryExamples(String grp) throws SQLException {
    var out = new ArrayList<Map<String, Object>>();
    String cls =
        "select merge_key, ads, case when distinct_workplace_sets = 1 and distinct_places = 1"
            + " and distinct_descriptions = 1 and distinct_wage_from = 1 then 'A' when"
            + " distinct_workplace_sets > 1 then 'B' when distinct_places > 1 then 'C' when"
            + " distinct_descriptions > 1 then 'D' else 'E' end as cat from ("
            + grp
            + ") g where ads > 1";
    for (String cat : List.of("A", "B", "C", "D", "E")) {
      try (Statement st = c.createStatement();
          ResultSet rs =
              st.executeQuery(
                  "select (select string_agg(source_ad_id, ',' order by source_ad_id) from"
                      + " (select a.source_ad_id from job_ad a where a.job_id = j.id order by 1"
                      + " limit 4) q) as ids, x.ads from ("
                      + cls
                      + ") x join job j on j.merge_key = x.merge_key where x.cat = '"
                      + cat
                      + "' order by x.ads desc limit 3")) {
        while (rs.next()) {
          out.add(
              row("category", cat, "group_ads", rs.getLong(2), "first_portalIds", rs.getString(1)));
        }
      }
    }
    return out;
  }

  private Map<String, Object> dates() throws SQLException {
    var out = new LinkedHashMap<String, Object>();
    String ref = "(select source_last_modified::date from crawl_run order by id desc limit 1)";
    out.put("reference_date (source_last_modified)", oneObject("select " + ref));
    var checks = new ArrayList<Map<String, Object>>();
    String[][] cs = {
      {"posted_at in the future", "posted_at > " + ref},
      {"posted_at null", "posted_at is null"},
      {"valid_until < posted_at", "valid_until < posted_at"},
      {"valid_until already past", "valid_until < " + ref},
      {"valid_until set", "valid_until is not null"},
      {"posted_at older than 1 year", "posted_at < " + ref + " - 365"},
      {"posted_at older than 3 years", "posted_at < " + ref + " - 1095"},
      {"changed_at null", "changed_at is null"},
      {"changed_at date < posted_at", "changed_at::date < posted_at"},
      {"changed_at date = posted_at", "changed_at::date = posted_at"},
      {"changed_at date > posted_at", "changed_at::date > posted_at"},
      {"changed_at in the future", "changed_at > " + ref + " + 1"},
      {"start_date < posted_at", "start_date < posted_at"},
      {"start_date more than 1 year after posted_at", "start_date > posted_at + 365"},
      {"start_date null", "start_date is null"}
    };
    for (String[] k : cs) {
      checks.add(
          row(
              "check",
              k[0],
              "ads",
              one("select count(*) from job_ad where " + k[1]),
              "area_ads",
              one("select count(*) from job_ad where (" + k[1] + ") and " + AREA),
              "example_portalIds",
              examples("select source_ad_id from job_ad where " + k[1] + " limit 5")));
    }
    out.put("checks", checks);
    out.put(
        "posted_at_range", rows("select min(posted_at) as min, max(posted_at) as max from job_ad"));
    return out;
  }

  private Map<String, Object> text() throws SQLException {
    var out = new LinkedHashMap<String, Object>();
    out.put(
        "title_null_or_empty_in_db",
        one("select count(*) from job_ad where title is null or btrim(title) = ''"));
    out.put(
        "title_null_rejected_by_not_null (all rejections naming title)",
        stats.rejected.entrySet().stream()
            .filter(e -> e.getKey().contains("title"))
            .mapToLong(Map.Entry::getValue)
            .sum());
    out.put(
        "longest_titles",
        rows(
            "select source_ad_id as portalId, length(title) as chars from job_ad order by 2 desc"
                + " limit 3"));
    out.put(
        "longest_descriptions",
        rows(
            "select source_ad_id as portalId, length(description) as chars from job_ad where"
                + " description is not null order by 2 desc limit 3"));
    out.put(
        "description_null_or_empty",
        one("select count(*) from job_ad where description is null or btrim(description) = ''"));
    out.put(
        "title_length_p50_p99",
        rows(
            "select percentile_cont(0.5) within group (order by length(title)) as p50,"
                + " percentile_cont(0.99) within group (order by length(title)) as p99 from"
                + " job_ad"));
    out.put("jobs_with_empty_title_norm", one("select count(*) from job where title_norm = ''"));
    return out;
  }

  private Map<String, Object> privacy() throws SQLException {
    var out = new LinkedHashMap<String, Object>();
    out.put("note", "Counts only; residual values are never printed.");
    out.put("ads_checked", one("select count(*) from job_ad"));
    out.put(
        "ads_with_email_in_description",
        one("select count(*) from job_ad where description ~ '" + EMAIL + "'"));
    out.put(
        "ads_with_email_anywhere_in_raw",
        one("select count(*) from job_ad where raw::text ~ '" + EMAIL + "'"));
    out.put(
        "ads_with_phone_like_digit_run_in_description (9+ digits, spaces/dots/dashes allowed)",
        one("select count(*) from job_ad where description ~ '[0-9]([ .-]?[0-9]){8,}'"));
    out.put(
        "ads_with_plus_followed_by_digit_in_description",
        one("select count(*) from job_ad where description ~ '[+][0-9]'"));
    out.put(
        "ads_with_text_containing_kontakt_in_description",
        one("select count(*) from job_ad where description ~* 'kontakt'"));
    out.put(
        "ads_with_a_line_starting_with_contact_word_in_description",
        one(
            "select count(*) from job_ad where description ~*"
                + " '(^|\\n)[[:space:]]*(kontakt|e-mail|email|tel)'"));
    out.put(
        "ads_with_prvniKontaktSeZamestnavatelem_in_raw",
        one("select count(*) from job_ad where raw::text like '%prvniKontakt%'"));
    out.put(
        "ads_with_email_or_telefon_key_in_raw",
        one(
            "select count(*) from job_ad where jsonb_path_exists(raw, '$.**.email') or"
                + " jsonb_path_exists(raw, '$.**.telefon')"));
    return out;
  }

  private Map<String, Object> preferredLanguage() throws SQLException {
    var out = new LinkedHashMap<String, Object>();
    out.put(
        "note",
        "Configured rule (score.languagePattern, score.languageCodes): the pattern is matched"
            + " against the lower-cased title and description, the codes against the languages"
            + " json, which carries codes instead of words. Enabled: "
            + language.enabled()
            + ".");
    String textMatch = textMatchSql();
    String codeMatch = codeMatchSql();
    out.put(
        "jobs_mentions_language_all",
        one("select count(*) from job_score where mentions_language"));
    out.put(
        "jobs_mentions_language_area",
        one(
            "select count(*) from job_score s where s.mentions_language and exists (select 1"
                + " from job_ad a where a.job_id = s.job_id and a."
                + AREA
                + ")"));
    out.put(
        "tier_distribution",
        rows(
            "select tier, count(*) as jobs, count(*) filter (where exists (select 1 from job_ad a"
                + " where a.job_id = job_score.job_id and a."
                + AREA
                + ")) as area_jobs from job_score group by 1 order by 1"));
    out.put("ads_with_language_code_all", one("select count(*) from job_ad a where " + codeMatch));
    out.put(
        "ads_with_language_code_area",
        one("select count(*) from job_ad a where " + codeMatch + " and a." + AREA));
    out.put(
        "area_ads_with_text_match_but_no_language_code",
        one(
            "select count(*) from job_ad a where a."
                + AREA
                + " and not ("
                + codeMatch
                + ") and ("
                + textMatch
                + ")"));
    out.put(
        "area_ad_portalIds_mentioning_language",
        examples(
            "select a.source_ad_id from job_ad a join job_score s on s.job_id = a.job_id where"
                + " s.mentions_language and a."
                + AREA
                + " order by 1 limit 10"));
    return out;
  }

  /** SQL condition: the configured pattern matches title or description (false when unset). */
  private String textMatchSql() {
    if (language.pattern() == null) {
      return "false";
    }
    String p = quote(language.pattern().pattern());
    return "lower(a.title) ~* " + p + " or lower(coalesce(a.description,'')) ~* " + p;
  }

  /** SQL condition: the languages json holds one of the configured codes (false when none). */
  private String codeMatchSql() {
    if (language.codes().isEmpty()) {
      return "false";
    }
    return language.codes().stream()
        .sorted()
        .map(c ->
            "lower(coalesce(a.languages::text,'')) like "
                + quote("%jazyk/" + c.toLowerCase(java.util.Locale.ROOT) + "\"%"))
        .collect(java.util.stream.Collectors.joining(" or "));
  }

  private static String quote(String s) {
    return "'" + s.replace("'", "''") + "'";
  }

  private Map<String, Object> cost() throws SQLException {
    var out = new LinkedHashMap<String, Object>();
    out.put("load_seconds", stats.loadMillis / 1000.0);
    out.put("database_size_mb", one("select pg_database_size(current_database()) / 1048576"));
    out.put(
        "table_sizes",
        rows(
            "select relname as table, pg_total_relation_size(c.oid) / 1048576 as total_mb,"
                + " c.reltuples::bigint as approx_rows from pg_class c join pg_namespace n on"
                + " n.oid = c.relnamespace where n.nspname = 'public' and c.relkind = 'r' and"
                + " relname in ('job_ad','job_ad_location','job','job_score','company',"
                + "'crawl_run') order by 2 desc"));
    return out;
  }

  // ---------------------------------------------------------------- helpers

  private void update(String sql) throws SQLException {
    try (Statement st = c.createStatement()) {
      st.execute(sql);
    }
  }

  private Object oneObject(String sql) throws SQLException {
    try (Statement st = c.createStatement();
        ResultSet rs = st.executeQuery(sql)) {
      return rs.next() ? norm(rs.getObject(1)) : null;
    }
  }

  private long one(String sql) throws SQLException {
    Object o = oneObject(sql);
    return o instanceof Number n ? n.longValue() : 0;
  }

  private String examples(String sql) throws SQLException {
    var l = new ArrayList<String>();
    try (Statement st = c.createStatement();
        ResultSet rs = st.executeQuery(sql)) {
      while (rs.next()) {
        l.add(rs.getString(1));
      }
    }
    return String.join(", ", l);
  }

  private List<Map<String, Object>> rows(String sql) throws SQLException {
    var out = new ArrayList<Map<String, Object>>();
    try (Statement st = c.createStatement();
        ResultSet rs = st.executeQuery(sql)) {
      ResultSetMetaData md = rs.getMetaData();
      while (rs.next()) {
        var r = new LinkedHashMap<String, Object>();
        for (int i = 1; i <= md.getColumnCount(); i++) {
          r.put(md.getColumnLabel(i), norm(rs.getObject(i)));
        }
        out.add(r);
      }
    }
    return out;
  }

  private static Object norm(Object o) {
    if (o == null
        || o instanceof Long
        || o instanceof Integer
        || o instanceof Boolean
        || o instanceof String) {
      return o;
    }
    if (o instanceof BigDecimal b) {
      BigDecimal s = b.setScale(2, RoundingMode.HALF_UP);
      return s.stripTrailingZeros().scale() <= 0
          ? (Object) s.longValue()
          : (Object) s.doubleValue();
    }
    if (o instanceof Double d) {
      return Math.round(d * 100) / 100.0;
    }
    return o.toString();
  }

  private static double pct(long a, long b) {
    return b == 0 ? 0 : Math.round(a * 10000.0 / b) / 100.0;
  }

  private static Map<String, Object> row(Object... kv) {
    var r = new LinkedHashMap<String, Object>();
    for (int i = 0; i < kv.length; i += 2) {
      r.put((String) kv[i], kv[i + 1]);
    }
    return r;
  }

  // ---------------------------------------------------------------- markdown

  public static String markdown(Map<String, Object> metrics, String preface, String forced) {
    var sb = new StringBuilder("# Phase 2 job model: validation against the real MPSV file\n\n");
    sb.append(preface).append("\n\n");
    sb.append("## Model changes forced by data\n\n").append(forced).append("\n\n");
    metrics.forEach((k, v) -> {
      sb.append("## ").append(k).append("\n\n");
      render(sb, v);
    });
    return sb.toString();
  }

  @SuppressWarnings("unchecked")
  private static void render(StringBuilder sb, Object v) {
    if (v instanceof Map<?, ?> mm) {
      for (var e : ((Map<String, Object>) mm).entrySet()) {
        Object x = e.getValue();
        if (x instanceof Map || x instanceof List) {
          sb.append("\n**").append(e.getKey()).append("**\n\n");
          render(sb, x);
        } else {
          sb.append("- ").append(e.getKey()).append(": ").append(x).append('\n');
        }
      }
      sb.append('\n');
    } else if (v instanceof List<?> l) {
      if (l.isEmpty()) {
        sb.append("(none)\n\n");
        return;
      }
      var first = (Map<String, Object>) l.get(0);
      sb.append("| ").append(String.join(" | ", first.keySet())).append(" |\n");
      sb.append("|").append("---|".repeat(first.size())).append('\n');
      for (Object r : l) {
        var cells = new ArrayList<String>();
        ((Map<String, Object>) r)
            .values()
            .forEach(x -> cells.add(String.valueOf(x).replace("|", "\\|")));
        sb.append("| ").append(String.join(" | ", cells)).append(" |\n");
      }
      sb.append('\n');
    }
  }
}
