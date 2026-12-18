package cz.jobsearcher.boards;

/**
 * One workplace of an ad, as the board gives it.
 *
 * @param locality town, possibly with a town part (for example "Town - Part"); never null
 * @param postalCode five digits without a space, or null
 * @param street street and number, or null
 */
public record BoardLocation(String locality, String postalCode, String street) {}
