package cz.jobsearcher.companies;

/** Subset of the ARES economic-subject detail. Code fields are kept as text, null if absent. */
public record AresSubject(
    String ico,
    String name,
    String seatAddressText,
    String regionCode,
    String districtCode,
    String municipalityCode,
    String ruianAddressCode,
    String legalFormCode,
    boolean active,
    String municipalityName,
    String postalCode) {}
