package cz.jobsearcher.boards;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import tools.jackson.databind.node.ObjectNode;

/**
 * One ad read from a board's detail page (with listing fields where the detail lacks them).
 *
 * @param sourceAdId the board's stable id of the ad
 * @param url the ad's public URL on the board
 * @param title the job title as shown
 * @param employerName the employer (or agency) as shown, or null
 * @param employerIco eight digits when the board shows the employer's IČO, else null
 * @param description plain text with contact blocks removed, or null
 * @param locations the workplaces; at least one
 * @param wageFrom gross wage lower bound, or null
 * @param wageTo gross wage upper bound, or null
 * @param wageUnit "month", "hour" or null
 * @param employmentTypes the board's own labels (for example "plný úvazek"); may be empty
 * @param postedAt the publication date, or null
 * @param validUntil the expiry date, or null when unknown or a placeholder
 * @param raw what was parsed (JSON-LD, listing fields), without any contact data
 */
public record BoardAd(
    String sourceAdId,
    String url,
    String title,
    String employerName,
    String employerIco,
    String description,
    List<BoardLocation> locations,
    BigDecimal wageFrom,
    BigDecimal wageTo,
    String wageUnit,
    List<String> employmentTypes,
    LocalDate postedAt,
    LocalDate validUntil,
    ObjectNode raw) {}
