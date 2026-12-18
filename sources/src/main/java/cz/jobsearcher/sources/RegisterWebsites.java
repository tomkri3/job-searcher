package cz.jobsearcher.sources;

import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Loads IČO to website mappings from open-data CSV registers. */
public final class RegisterWebsites {

  private static final Pattern HOST =
      Pattern.compile("[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+");
  private static final Pattern SEPARATORS = Pattern.compile("[\\s,;|]+");

  private RegisterWebsites() {}

  /**
   * NRPZS (health-care providers) export: semicolon separated, columns {@code Ico} and {@code
   * PoskytovatelWeb}; Windows-1250 or UTF-8.
   */
  public static Map<String, List<String>> loadNrpzs(Path csv) throws IOException {
    return loadCsv(csv, ';', "Ico", "PoskytovatelWeb");
  }

  /** Generic loader for a CSV with an IČO column and a website column. */
  public static Map<String, List<String>> loadCsv(
      Path csv, char delimiter, String icoColumn, String webColumn) throws IOException {
    List<List<String>> rows = parseCsv(decode(Files.readAllBytes(csv)), delimiter);
    Map<String, List<String>> out = new LinkedHashMap<>();
    if (rows.isEmpty()) {
      return out;
    }
    List<String> header = rows.get(0);
    int icoIdx = header.indexOf(icoColumn);
    int webIdx = header.indexOf(webColumn);
    if (icoIdx < 0 || webIdx < 0) {
      throw new IOException("missing column " + icoColumn + " or " + webColumn + " in " + csv);
    }
    for (int i = 1; i < rows.size(); i++) {
      List<String> row = rows.get(i);
      if (row.size() <= Math.max(icoIdx, webIdx)) {
        continue;
      }
      String ico = normalizeIco(row.get(icoIdx));
      if (ico == null) {
        continue;
      }
      for (String domain : normalizeWebsites(row.get(webIdx))) {
        List<String> list = out.computeIfAbsent(ico, k -> new ArrayList<>());
        if (!list.contains(domain)) {
          list.add(domain);
        }
      }
    }
    return out;
  }

  /** Pads to 8 digits; returns null if the value is not a plausible IČO. */
  static String normalizeIco(String raw) {
    String digits = raw == null ? "" : raw.strip();
    if (digits.isEmpty() || digits.length() > 8 || !digits.chars().allMatch(Character::isDigit)) {
      return null;
    }
    return "0".repeat(8 - digits.length()) + digits;
  }

  /** Splits a free-text website field into lowercase hosts without scheme, "www." and path. */
  public static List<String> normalizeWebsites(String raw) {
    List<String> out = new ArrayList<>();
    if (raw == null || raw.isBlank()) {
      return out;
    }
    for (String part : SEPARATORS.split(raw.strip())) {
      String host = host(part);
      if (host != null && !out.contains(host)) {
        out.add(host);
      }
    }
    return out;
  }

  private static String host(String part) {
    String s = part.strip().toLowerCase(Locale.ROOT);
    if (s.isEmpty()) {
      return null;
    }
    if (!s.contains("://")) {
      s = "http://" + s;
    }
    String host;
    try {
      host = URI.create(s).getHost();
    } catch (IllegalArgumentException e) {
      return null;
    }
    if (host == null) {
      return null;
    }
    if (host.startsWith("www.")) {
      host = host.substring(4);
    }
    return HOST.matcher(host).matches() ? host : null;
  }

  private static String decode(byte[] bytes) {
    try {
      return StandardCharsets.UTF_8
          .newDecoder()
          .onMalformedInput(CodingErrorAction.REPORT)
          .decode(ByteBuffer.wrap(bytes))
          .toString();
    } catch (CharacterCodingException e) {
      return new String(bytes, java.nio.charset.Charset.forName("windows-1250"));
    }
  }

  /** Minimal RFC 4180 style parser: quoted fields, doubled quotes, embedded newlines. */
  static List<List<String>> parseCsv(String text, char delimiter) {
    List<List<String>> rows = new ArrayList<>();
    List<String> row = new ArrayList<>();
    StringBuilder field = new StringBuilder();
    boolean quoted = false;
    int n = text.length();
    int start = n > 0 && text.charAt(0) == '﻿' ? 1 : 0;
    for (int i = start; i < n; i++) {
      char c = text.charAt(i);
      if (quoted) {
        if (c == '"') {
          if (i + 1 < n && text.charAt(i + 1) == '"') {
            field.append('"');
            i++;
          } else {
            quoted = false;
          }
        } else {
          field.append(c);
        }
      } else if (c == '"') {
        quoted = true;
      } else if (c == delimiter) {
        row.add(field.toString());
        field.setLength(0);
      } else if (c == '\n' || c == '\r') {
        if (c == '\r' && i + 1 < n && text.charAt(i + 1) == '\n') {
          i++;
        }
        row.add(field.toString());
        field.setLength(0);
        if (!(row.size() == 1 && row.get(0).isEmpty())) {
          rows.add(row);
        }
        row = new ArrayList<>();
      } else {
        field.append(c);
      }
    }
    if (field.length() > 0 || !row.isEmpty()) {
      row.add(field.toString());
      rows.add(row);
    }
    return rows;
  }
}
