package cz.jobsearcher.websites;

/** What confirmed a website. */
public enum EvidenceType {
  /** The company's IČO (or DIČ) was found on a page of the site. */
  ICO,
  /** The distinctive name tokens and the street + house number, or PSČ, were found on one page. */
  NAME_AND_ADDRESS
}
