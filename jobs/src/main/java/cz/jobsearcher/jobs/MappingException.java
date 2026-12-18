package cz.jobsearcher.jobs;

/** An ad that cannot be mapped (e.g. an unparsable date). Never coerced; counted and skipped. */
public final class MappingException extends RuntimeException {
  private final String portalId;
  private final String field;

  public MappingException(String portalId, String field, String message) {
    super(field + ": " + message);
    this.portalId = portalId;
    this.field = field;
  }

  public String portalId() {
    return portalId;
  }

  public String field() {
    return field;
  }
}
