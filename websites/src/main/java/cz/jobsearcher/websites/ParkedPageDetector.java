package cz.jobsearcher.websites;

import java.util.List;

/** Detects parked / for-sale / hosting-placeholder pages. */
public final class ParkedPageDetector {
  private ParkedPageDetector() {}

  private static final List<String> MARKERS =
      List.of(
          "domena je na prodej",
          "domena na prodej",
          "tato domena je na prodej",
          "domena je zaparkovana",
          "zaparkovana domena",
          "domena je k prodeji",
          "this domain is for sale",
          "domain is for sale",
          "domain for sale",
          "buy this domain",
          "this domain may be for sale",
          "domain is parked",
          "parked domain",
          "parked free",
          "welcome to nginx",
          "apache2 ubuntu default page",
          "apache2 debian default page",
          "test page for the apache",
          "it works!",
          "default web site page",
          "domena byla uspesne zaregistrovana",
          "tato domena byla zaregistrovana",
          "web neni nakonfigurovan",
          "stranky jsou v priprave",
          "index of /",
          "iis windows server",
          "plesk default page",
          "default parallels plesk panel page");

  /** Placeholder pages are short; a marker inside a large real page does not count. */
  private static final int MAX_TEXT = 3000;

  public static boolean isParked(String title, String text) {
    String t = Text.fold(title + " " + text).replaceAll("\\s+", " ");
    if (t.length() > MAX_TEXT) {
      return false;
    }
    for (String m : MARKERS) {
      if (t.contains(m)) {
        return true;
      }
    }
    return false;
  }
}
