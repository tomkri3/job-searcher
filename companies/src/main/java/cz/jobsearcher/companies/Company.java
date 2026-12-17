package cz.jobsearcher.companies;

/**
 * One active economic subject from RES.
 *
 * @param ico 8-digit IČO with leading zeros
 * @param maxEmployees upper bound of the band, null if open-ended or not stated
 */
public record Company(
    String ico,
    String name,
    String legalFormCode,
    String legalFormLabel,
    boolean naturalPerson,
    String katpoCode,
    int minEmployees,
    Integer maxEmployees,
    String nace,
    String districtCode,
    String municipalityCode,
    String municipalityName,
    String addressText,
    String postalCode,
    String ruianAddressCode) {}
