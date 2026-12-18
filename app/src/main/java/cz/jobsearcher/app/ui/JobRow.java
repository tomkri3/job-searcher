package cz.jobsearcher.app.ui;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** One row of the {@code job_list} view: an open job in the area, with its newest listing. */
record JobRow(
    long jobId,
    String employerIco,
    String employer,
    Instant firstSeenAt,
    int tier,
    boolean technical,
    boolean manual,
    boolean languageJob,
    String sourceAdId,
    String title,
    String czIsco,
    Integer places,
    BigDecimal wageFrom,
    BigDecimal wageTo,
    String wageUnit,
    LocalDate postedAt,
    String education,
    List<String> employment,
    boolean newestMentionsLanguage,
    LocalDate languagePostedAt,
    int openAds,
    String townCode,
    String townName,
    String reviewState,
    String note) {

  boolean hidden() {
    return "hidden".equals(reviewState);
  }
}
