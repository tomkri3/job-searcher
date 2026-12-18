package cz.jobsearcher.jobs;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Maps one MPSV ad ({@code polozky[]}) to a {@link JobAdRow}. Values are passed through as they
 * are; nothing is coerced into range (the database constraints decide). Contact data
 * (prvniKontaktSeZamestnavatelem, e-mail and phone of workplaces, e-mails and phone numbers in
 * text) never leaves this class.
 */
public final class JobAdMapper {
  private static final Pattern CHINESE =
      Pattern.compile("čínsk|čínštin|chinese|mandarin|中文|jazyk/cinj");

  private final Area area;

  public JobAdMapper(Area area) {
    this.area = area;
  }

  public JobAdRow map(JsonNode ad) {
    String portalId = text(ad.path("portalId"));
    if (portalId == null) {
      throw new MappingException(null, "portalId", "missing");
    }
    ObjectNode raw = (ObjectNode) ad.deepCopy();
    JsonNode loc = ad.path("mistoVykonuPrace");

    String description = Text.scrubDescription(text(ad.path("upresnujiciInformace").path("cs")));
    if (description != null && description.isBlank()) {
      description = null;
    }
    scrubRaw(raw, description);

    String title = text(ad.path("pozadovanaProfese").path("cs"));
    JsonNode employer = ad.path("zamestnavatel");
    String wageUnit = lastPart(idCode(ad.path("typMzdy")));
    wageUnit =
        switch (wageUnit == null ? "" : wageUnit) {
          case "mesic" -> "month";
          case "hod" -> "hour";
          default -> wageUnit;
        };

    List<String> employment = new ArrayList<>();
    for (JsonNode t : ad.path("pracovnePravniVztahy")) {
      employment.add(lastPart(idCode(t)));
    }
    JsonNode langs = ad.path("pozadovanaJazykovaZnalost");
    String languagesJson = langs.isArray() && !langs.isEmpty() ? langs.toString() : null;

    List<JobAdRow.Location> locations = locations(loc);
    String rawJson = raw.toString();
    String hashInput = rawJson;
    String searchable =
        (title == null ? "" : title)
            + "\n"
            + (description == null ? "" : description)
            + "\n"
            + (languagesJson == null ? "" : languagesJson);
    return new JobAdRow(
        portalId,
        text(ad.path("urlAdresa")),
        title,
        Text.titleNorm(title),
        text(employer.path("ico")),
        text(employer.path("nazev")),
        lastPart(idCode(ad.path("profeseCzIsco"))),
        integer(portalId, "pocetMist", ad.path("pocetMist")),
        decimal(portalId, "mesicniMzdaOd", ad.path("mesicniMzdaOd")),
        decimal(portalId, "mesicniMzdaDo", ad.path("mesicniMzdaDo")),
        wageUnit,
        decimal(portalId, "pocetHodinTydne", ad.path("pocetHodinTydne")),
        lastPart(idCode(ad.path("smennost"))),
        lastPart(idCode(ad.path("minPozadovaneVzdelani"))),
        employment.isEmpty() ? null : employment,
        languagesJson,
        description,
        date(portalId, "datumVlozeni", ad.path("datumVlozeni")),
        instant(portalId, "datumZmeny", ad.path("datumZmeny")),
        date(portalId, "expirace", ad.path("expirace")),
        date(portalId, "terminZahajeniPracovnihoPomeru", ad.path("terminZahajeniPracovnihoPomeru")),
        locationKind(loc),
        locations,
        sha256(hashInput),
        rawJson,
        CHINESE.matcher(searchable.toLowerCase(Locale.ROOT)).find());
  }

  // ---------------------------------------------------------------- location

  static String locationKind(JsonNode loc) {
    String type = lastPart(idCode(loc.path("typMistaVykonuPrace")));
    if (type != null) {
      switch (type) {
        case "obec":
          return "municipality";
        case "adrprov":
          return "address";
        case "okres":
          return "district";
        case "celaCR":
          return "country";
        default:
          break;
      }
    }
    String free = text(loc.path("adresaText"));
    return free != null && !free.isBlank() ? "free_text" : "unknown";
  }

  private List<JobAdRow.Location> locations(JsonNode loc) {
    Set<JobAdRow.Location> out = new LinkedHashSet<>();
    List<JobAdRow.Location> addresses = new ArrayList<>();
    for (JsonNode p : loc.path("pracoviste")) {
      JsonNode a = p.path("adresa");
      if (a.isObject()) {
        addresses.add(
            location(
                lastPart(idCode(a.path("obec"))),
                lastPart(idCode(a.path("okres"))),
                lastPart(idCode(a.path("kraj"))),
                text(a.path("kodAdresnihoMista")),
                addressText(a),
                text(a.path("psc"))));
      }
    }
    String obec = lastPart(idCode(loc.path("obec")));
    if (obec != null && addresses.stream().noneMatch(a -> obec.equals(a.municipalityCode()))) {
      out.add(location(obec, null, null, null, null, null));
    }
    out.addAll(addresses);
    for (JsonNode o : loc.path("okresy")) {
      out.add(location(null, lastPart(idCode(o)), null, null, null, null));
    }
    String free = text(loc.path("adresaText"));
    if (free != null && !free.isBlank()) {
      out.add(location(null, null, null, null, Text.stripContacts(free), null));
    }
    return List.copyOf(out);
  }

  private JobAdRow.Location location(
      String municipality,
      String district,
      String region,
      String ruian,
      String address,
      String postal) {
    return new JobAdRow.Location(
        municipality, district, region, ruian, address, postal, area.contains(municipality));
  }

  private static String addressText(JsonNode a) {
    List<String> parts = new ArrayList<>();
    String street = text(a.path("ulice").path("nazev"));
    String number = text(a.path("cisloDomovni"));
    String orient = text(a.path("cisloOrientacni"));
    if (number != null && orient != null) {
      number = number + "/" + orient;
    } else if (number == null) {
      number = orient;
    }
    String streetPart = street == null ? number : (number == null ? street : street + " " + number);
    for (String s :
        new String[] {streetPart, text(a.path("nazevCastiObce")), text(a.path("dodatekAdresy"))}) {
      if (s != null && !s.isBlank()) {
        parts.add(s.trim());
      }
    }
    return parts.isEmpty() ? null : Text.stripContacts(String.join(", ", parts));
  }

  // ---------------------------------------------------------------- privacy

  private static void scrubRaw(ObjectNode raw, String description) {
    raw.remove("prvniKontaktSeZamestnavatelem");
    for (JsonNode p : raw.path("mistoVykonuPrace").path("pracoviste")) {
      if (p instanceof ObjectNode o) {
        o.remove("email");
        o.remove("telefon");
      }
    }
    scrubStrings(raw);
    JsonNode info = raw.path("upresnujiciInformace");
    if (info instanceof ObjectNode o && o.has("cs")) {
      o.put("cs", description);
    }
  }

  private static void scrubStrings(JsonNode n) {
    if (n instanceof ObjectNode o) {
      for (String name : List.copyOf(o.propertyNames())) {
        JsonNode v = o.get(name);
        if (v.isString()) {
          o.put(name, Text.stripContacts(v.asString()));
        } else {
          scrubStrings(v);
        }
      }
    } else if (n instanceof ArrayNode a) {
      for (int i = 0; i < a.size(); i++) {
        JsonNode v = a.get(i);
        if (v.isString()) {
          a.set(i, a.stringNode(Text.stripContacts(v.asString())));
        } else {
          scrubStrings(v);
        }
      }
    }
  }

  // ---------------------------------------------------------------- scalars

  private static String text(JsonNode n) {
    return n == null || n.isMissingNode() || n.isNull() ? null : n.asString();
  }

  /** The text of an {@code {"id": "Type/code"}} object, or null. */
  private static String idCode(JsonNode n) {
    return text(n.path("id"));
  }

  /** "Obec/554782" gives "554782"; a string without slash is returned as is. */
  private static String lastPart(String id) {
    if (id == null) {
      return null;
    }
    int i = id.lastIndexOf('/');
    return i < 0 ? id : id.substring(i + 1);
  }

  private static Integer integer(String portalId, String field, JsonNode n) {
    if (n.isMissingNode() || n.isNull()) {
      return null;
    }
    if (!n.isNumber() || !n.isIntegralNumber()) {
      throw new MappingException(portalId, field, "not an integer");
    }
    return n.intValue();
  }

  private static BigDecimal decimal(String portalId, String field, JsonNode n) {
    if (n.isMissingNode() || n.isNull()) {
      return null;
    }
    if (!n.isNumber()) {
      throw new MappingException(portalId, field, "not a number");
    }
    return n.decimalValue();
  }

  private static LocalDate date(String portalId, String field, JsonNode n) {
    String s = text(n);
    if (s == null) {
      return null;
    }
    try {
      return s.length() > 10
          ? Instant.parse(s).atZone(java.time.ZoneOffset.UTC).toLocalDate()
          : LocalDate.parse(s);
    } catch (DateTimeParseException e) {
      throw new MappingException(portalId, field, "unparsable date");
    }
  }

  private static Instant instant(String portalId, String field, JsonNode n) {
    String s = text(n);
    if (s == null) {
      return null;
    }
    try {
      return Instant.parse(s);
    } catch (DateTimeParseException e) {
      throw new MappingException(portalId, field, "unparsable timestamp");
    }
  }

  static String sha256(String s) {
    try {
      byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(d);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
