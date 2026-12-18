package cz.jobsearcher.app.ui;

import cz.jobsearcher.app.AppProperties;
import cz.jobsearcher.app.ui.JobRepository.Listing;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;

/** Builds the job page. */
@Service
class DetailService {
  private static final String MAP_URL = "https://mapy.cz/zakladni?q=";
  private static final int LONG_RUNNING_DAYS = 30;

  record Chip(String text, boolean caveat) {}

  record Link(String text, String url) {}

  /** A requirements table row; {@code differs} shades it. */
  record Requirement(String label, List<String> values, boolean differs) {}

  record Detail(
      JobRow job,
      String applyUrl,
      String applyNote,
      List<Chip> chips,
      boolean saved,
      boolean applied,
      String note,
      String summary,
      List<String> columns,
      List<Requirement> requirements,
      List<Link> olderLinks,
      boolean multiple,
      String workingTime,
      String vacancies,
      String address,
      String mapUrl,
      String description,
      String companyName,
      String companySeat,
      String companyUrl,
      List<Link> otherJobs,
      List<Link> otherSources) {}

  private final JobRepository repo;
  private final OfferService offers;
  private final AppProperties.Ui ui;
  private final Clock clock;

  DetailService(JobRepository repo, OfferService offers, AppProperties properties, Clock clock) {
    this.repo = repo;
    this.offers = offers;
    this.ui = properties.ui();
    this.clock = clock;
  }

  Optional<Detail> detail(long jobId) {
    Optional<JobRow> found = repo.job(jobId);
    if (found.isEmpty()) {
      return Optional.empty();
    }
    JobRow job = found.get();
    List<Listing> ads = repo.openListings(jobId);
    if (ads.isEmpty()) {
      return Optional.empty();
    }
    Listing newest = ads.get(0);
    String lang = ui.languageName();
    boolean multiple = ads.size() >= 2;

    var chips = new ArrayList<Chip>();
    if (job.tier() == 1) {
      String reason = offers.reason(job);
      if (reason.startsWith("Pozor:")) {
        String shortText =
            job.newestMentionsLanguage()
                ? null
                : (job.languagePostedAt() != null
                    ? lang + " jen ve starším inzerátu"
                    : lang + " už není v aktuálních inzerátech");
        if (shortText != null) {
          chips.add(new Chip(shortText, true));
        }
      }
      if (job.technical()) {
        chips.add(new Chip("Podle Úřadu práce spíš technická práce", true));
      } else if (job.manual()) {
        chips.add(new Chip("Podle Úřadu práce spíš manuální práce", true));
      }
    }
    chips.add(new Chip("Inzerát je aktivní", false));
    LocalDate today = LocalDate.now(clock);
    repo.firstListed(jobId)
        .filter(d -> d.isBefore(today.minusDays(LONG_RUNNING_DAYS)))
        .ifPresent(
            d -> chips.add(new Chip("Firma tuto pozici inzeruje od " + Czech.monthYear(d), false)));

    List<String> columns = new ArrayList<>();
    for (int i = 0; i < ads.size(); i++) {
      columns.add(
          (i == 0 ? "Novější inzerát, " : "Starší inzerát, ")
              + Czech.longDate(ads.get(i).postedAt()));
    }
    if (!multiple) {
      columns = List.of("Inzerát, " + Czech.longDate(newest.postedAt()));
    }
    List<Requirement> reqs = new ArrayList<>();
    reqs.add(requirement("Vzdělání", ads, a -> orUnknown(Codes.education(a.education()))));
    reqs.add(requirement(lang, ads, a -> a.mentionsLanguage() ? "uvedena" : "nezmiňuje"));
    reqs.add(requirement("Nástup", ads, a -> Czech.longDate(a.startDate())));
    reqs.add(
        requirement(
            "Mzda",
            ads,
            a -> {
              String w = Czech.wage(a.wageFrom(), a.wageTo(), a.wageUnit());
              return w == null ? "neuvedeno" : "hour".equals(a.wageUnit()) ? w : w + " měsíčně";
            }));
    reqs.add(requirement("Úvazek", ads, a -> orUnknown(Codes.contracts(a.employment()))));

    String summary = null;
    if (multiple) {
      var parts = new ArrayList<String>();
      String edu = Codes.education(newest.education());
      if (newest.education() != null) {
        parts.add(
            Codes.basicEducation(newest.education())
                ? (newest.education().equals("bezVzdel")
                    ? "vzdělání nevyžaduje"
                    : "stačí základní vzdělání")
                : "vyžaduje vzdělání: " + edu);
      }
      // language names are feminine in Czech (čeština, angličtina…): "<jazyk> uvedena"
      parts.add(Czech.lowerFirst(lang) + (newest.mentionsLanguage() ? " uvedena" : " neuvedena"));
      summary =
          "Novější inzerát ("
              + Czech.shortDate(newest.postedAt())
              + "): "
              + String.join(", ", parts)
              + ".";
    }
    List<Link> older = new ArrayList<>();
    for (int i = 1; i < ads.size(); i++) {
      Listing a = ads.get(i);
      older.add(new Link("Starší inzerát z " + Czech.shortDate(a.postedAt()), applyUrl(a)));
    }

    var work = new ArrayList<String>();
    work.add(Codes.contracts(newest.employment()));
    work.add(Codes.shift(newest.shift()));
    if (newest.hoursPerWeek() != null) {
      work.add(Czech.number(newest.hoursPerWeek()) + " h týdně");
    }
    var place = repo.workplace(newest.id());
    String address = null;
    String town = place.map(JobRepository.Workplace::town).orElse(job.townName());
    if (place.isPresent()) {
      var w = place.get();
      address = Address.format(w.address(), w.postalCode(), town);
    }
    if (address == null || address.isBlank()) {
      address = job.townName();
    }
    String mapUrl =
        address == null || address.isBlank()
            ? null
            : MAP_URL + URLEncoder.encode(address, StandardCharsets.UTF_8);

    var company = repo.company(job.employerIco());
    String companyName = company.map(JobRepository.Company::name).orElse(job.employer());
    String seat = company.map(JobRepository.Company::seat).orElse(null);
    String companyUrl =
        job.employerIco() != null
            ? "/?firma=" + job.employerIco()
            : "/?q="
                + URLEncoder.encode(
                    job.employer() == null ? "" : job.employer(), StandardCharsets.UTF_8);
    List<Link> others =
        job.employerIco() == null
            ? List.of()
            : repo.allJobs().stream()
                .filter(o -> job.employerIco().equals(o.employerIco()))
                .filter(o -> o.jobId() != jobId && !o.hidden())
                .map(o -> new Link(o.title(), "/nabidka/" + o.jobId()))
                .toList();

    return Optional.of(
        new Detail(
            job,
            applyUrl(newest),
            applyNote(newest),
            chips,
            "saved".equals(job.reviewState()),
            "applied".equals(job.reviewState()),
            job.note(),
            summary,
            columns,
            reqs,
            older,
            multiple,
            Czech.join(", ", work),
            newest.places() == null ? "neuvedeno" : String.valueOf(newest.places()),
            address,
            mapUrl,
            newest.description(),
            companyName,
            seat,
            companyUrl,
            others,
            otherSources(ads)));
  }

  private static final String MPSV = "mpsv";

  private static String applyNote(Listing newest) {
    if (MPSV.equals(newest.sourceCode())) {
      return "Otevře inzerát z "
          + Czech.shortDate(newest.postedAt())
          + " na portálu Úřadu práce, kde je i kontakt na firmu";
    }
    return "Otevře inzerát na " + newest.sourceName() + ", kde je i kontakt na firmu.";
  }

  /** One link per other source with an open ad of the job (its newest ad there). */
  private List<Link> otherSources(List<Listing> ads) {
    Listing newest = ads.get(0);
    var seen = new java.util.LinkedHashMap<String, Listing>();
    for (Listing a : ads) {
      if (!a.sourceCode().equals(newest.sourceCode())) {
        seen.putIfAbsent(a.sourceCode(), a);
      }
    }
    return seen.values().stream()
        .map(
            a -> new Link(MPSV.equals(a.sourceCode()) ? "Úřad práce" : a.sourceName(), applyUrl(a)))
        .toList();
  }

  String applyUrl(Listing ad) {
    if (!MPSV.equals(ad.sourceCode()) && ad.url() != null && !ad.url().isBlank()) {
      return ad.url();
    }
    return ui.applyUrlTemplate()
        .replace("{id}", URLEncoder.encode(ad.sourceAdId(), StandardCharsets.UTF_8));
  }

  private static String orUnknown(String s) {
    return s == null ? "neuvedeno" : s;
  }

  private static Requirement requirement(
      String label, List<Listing> ads, java.util.function.Function<Listing, String> value) {
    List<String> values = ads.stream().map(value).toList();
    return new Requirement(label, values, values.stream().distinct().count() > 1);
  }
}
