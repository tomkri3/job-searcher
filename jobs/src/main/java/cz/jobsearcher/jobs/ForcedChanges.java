package cz.jobsearcher.jobs;

/** Narrative for the "Model changes forced by data" section. */
final class ForcedChanges {
  private ForcedChanges() {}

  static String text(LoadStats s) {
    return """
    Changes made in V3 because of the real data:

    1. wage_from and wage_to are numeric(10,2), not integer. %d ads carry fractional wages
       (hourly rates such as 148.3). An integer column would round them silently, which the
       brief forbids; so the type was widened rather than coerced.
    2. The language rule also reads the MPSV language code. The languages json holds codes, not
       words, so the plain regex over it never matches; the configured codes are matched against
       it instead (see section 10 for the numbers).
    3. description is stored as null (not an empty string) when nothing is left after the
       privacy scrub.

    Checked and NOT forced (the model held): title is never null or empty, employer IČOs are
    all 8 digits (or absent: %d ads), places_count > 0 and wage_to >= wage_from never failed,
    cz_isco always matched ^[0-9]{1,5}$, there were no duplicate portalIds.

    Open decision, not changed: %d ads (%d distinct IČOs) name an employer that is neither in
    the area list nor in the local RES file, so they are rejected by the employer foreign key
    (job_employer_ico_fkey). Options: store them with employer_ico null and keep the name, add
    a placeholder company row, or drop the foreign key on job_ad. The brief fixed the foreign
    key, so the ads are counted as rejected (section 1).

    Not a constraint failure but worth knowing: ads with no workplace row (country-wide, no
    address, unknown) are loaded with zero job_ad_location rows; the brief says 1..n.
    """
        .formatted(
            s.fractionalWages,
            s.adsWithoutEmployerIco,
            s.adsEmployerNotInRes,
            s.missingIcos.size());
  }
}
