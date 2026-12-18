package cz.jobsearcher.jobs;

import cz.jobsearcher.boards.BoardAd;
import cz.jobsearcher.boards.BoardLocation;
import cz.jobsearcher.jobs.boards.Localities;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import tools.jackson.databind.node.ObjectNode;

/**
 * Maps a {@link BoardAd} to a {@link JobAdRow}: the same title normalisation and content hash as
 * the MPSV ads, workplaces resolved to area municipalities by {@link Localities}, the employer
 * taken from the ad's IČO or, failing that, from the one company of that name. Contact data in the
 * text is removed. CZ-ISCO is always null (boards have none).
 */
public final class BoardAdMapper {
  private static final Pattern ICO = Pattern.compile("[0-9]{8}");

  private final Localities localities;
  private final LanguageMatch language;
  private final EmployerNames employers;

  public BoardAdMapper(Localities localities, LanguageMatch language, EmployerNames employers) {
    this.localities = localities;
    this.language = language;
    this.employers = employers;
  }

  public JobAdRow map(BoardAd ad) {
    String id = ad.sourceAdId();
    if (id == null || id.isBlank()) {
      throw new MappingException(null, "sourceAdId", "missing");
    }
    if (ad.title() == null || ad.title().isBlank()) {
      throw new MappingException(id, "title", "missing");
    }
    String title = ad.title().strip();
    String description = ad.description() == null ? null : Text.stripContacts(ad.description());
    if (description != null && description.isBlank()) {
      description = null;
    }

    String ico = ad.employerIco() == null ? null : ad.employerIco().strip();
    if (ico != null && !ICO.matcher(ico).matches()) {
      ico = null;
    }
    if (ico == null) {
      ico = employers.ico(ad.employerName()).orElse(null);
    }

    List<JobAdRow.Location> locations = new ArrayList<>();
    boolean street = false;
    boolean known = false;
    boolean text = false;
    for (BoardLocation l : ad.locations()) {
      String code = localities.code(l.locality()).orElse(null);
      locations.add(
          new JobAdRow.Location(
              code, null, null, null, addressText(l, code != null), l.postalCode(), code != null));
      street |= l.street() != null && !l.street().isBlank();
      known |= code != null;
      text |= l.locality() != null && !l.locality().isBlank();
    }
    String kind = street ? "address" : known ? "municipality" : text ? "free_text" : "unknown";

    ObjectNode raw = ad.raw() == null ? null : ad.raw().deepCopy();
    if (raw == null) {
      raw = tools.jackson.databind.json.JsonMapper.builder().build().createObjectNode();
    }
    JobAdMapper.scrubStrings(raw);
    String rawJson = raw.toString();
    String hashInput =
        String.join(
            "\u0000",
            rawJson,
            title,
            String.valueOf(description),
            String.valueOf(ad.wageFrom()),
            String.valueOf(ad.wageTo()),
            String.valueOf(ad.wageUnit()),
            String.valueOf(ad.postedAt()),
            String.valueOf(ad.validUntil()),
            String.valueOf(ad.employerName()),
            String.valueOf(ad.employmentTypes()),
            String.valueOf(ad.locations()));
    List<String> employment =
        ad.employmentTypes() == null || ad.employmentTypes().isEmpty()
            ? null
            : List.copyOf(ad.employmentTypes());
    return new JobAdRow(
        id,
        ad.url(),
        title,
        Text.titleNorm(title),
        ico,
        ad.employerName() == null ? null : ad.employerName().strip(),
        null,
        null,
        ad.wageFrom(),
        ad.wageTo(),
        ad.wageUnit(),
        null,
        null,
        null,
        employment,
        null,
        description,
        ad.postedAt(),
        null,
        ad.validUntil(),
        null,
        kind,
        List.copyOf(locations),
        JobAdMapper.sha256(hashInput),
        rawJson,
        language.matches(title, description, null));
  }

  /**
   * The street, and the locality text when it did not resolve to an area municipality. The postal
   * code and the town of a resolved locality are columns of their own (the UI joins them to the
   * street), so they are not repeated here. Contact data removed; null when nothing is left.
   */
  static String addressText(BoardLocation l, boolean resolved) {
    List<String> parts = new ArrayList<>();
    if (l.street() != null && !l.street().isBlank()) {
      parts.add(l.street().strip());
    }
    if (!resolved && l.locality() != null && !l.locality().isBlank()) {
      parts.add(l.locality().strip());
    }
    return parts.isEmpty() ? null : Text.stripContacts(String.join(", ", parts));
  }
}
