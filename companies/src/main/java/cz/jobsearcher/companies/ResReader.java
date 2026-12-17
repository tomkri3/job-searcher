package cz.jobsearcher.companies;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Streams the RES CSV and emits companies matching a {@link CompanyFilter}. */
public final class ResReader {

  private ResReader() {}

  /** Streams the file row by row (constant memory) and passes matching companies to the sink. */
  public static long read(Path csv, CompanyFilter filter, Consumer<Company> sink) {
    long count = 0;
    try (BufferedReader reader = Files.newBufferedReader(csv, StandardCharsets.UTF_8)) {
      var csvReader = new CsvReader(reader);
      List<String> header = csvReader.next();
      if (header == null) {
        return 0;
      }
      if (!header.isEmpty() && header.get(0).startsWith("﻿")) {
        header.set(0, header.get(0).substring(1));
      }
      Map<String, Integer> idx = new HashMap<>();
      for (int i = 0; i < header.size(); i++) {
        idx.put(header.get(i).trim(), i);
      }
      for (String required : List.of("ICO", "OKRESLAU", "ICZUJ", "KATPO", "DDATZAN", "FIRMA")) {
        if (!idx.containsKey(required)) {
          throw new IllegalArgumentException("RES header lacks column " + required);
        }
      }
      List<String> row;
      while ((row = csvReader.next()) != null) {
        Row r = new Row(row, idx);
        if (filter.activeOnly() && !r.get("DDATZAN").isBlank()) {
          continue;
        }
        if (!filter.districtCodes().isEmpty()
            && !filter.districtCodes().contains(r.get("OKRESLAU"))) {
          continue;
        }
        if (!filter.municipalityCodes().isEmpty()
            && !filter.municipalityCodes().contains(r.get("ICZUJ"))) {
          continue;
        }
        if (!filter.matchesMunicipalityName(r.get("OBEC_TEXT"))) {
          continue;
        }
        EmployeeBand band = EmployeeBand.ofCode(r.get("KATPO"));
        if (!filter.matchesBand(band)) {
          continue;
        }
        sink.accept(toCompany(r, band));
        count++;
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return count;
  }

  /** Convenience: collects the matches into a list (the result, not the file, must fit memory). */
  public static List<Company> readAll(Path csv, CompanyFilter filter) {
    var out = new java.util.ArrayList<Company>();
    read(csv, filter, out::add);
    return List.copyOf(out);
  }

  private static Company toCompany(Row r, EmployeeBand band) {
    String forma = r.get("FORMA");
    String ico = r.get("ICO");
    if (ico.length() < 8) {
      ico = "0".repeat(8 - ico.length()) + ico;
    }
    return new Company(
        ico,
        r.get("FIRMA"),
        forma,
        LegalForm.label(forma),
        LegalForm.isNaturalPerson(forma),
        band.code(),
        band.min(),
        band.max(),
        r.get("NACE"),
        r.get("OKRESLAU"),
        r.get("ICZUJ"),
        r.get("OBEC_TEXT"),
        address(r),
        r.get("PSC"),
        r.get("KODADM"));
  }

  private static String address(Row r) {
    String text = r.get("TEXTADR");
    if (!text.isBlank()) {
      return text;
    }
    String street = r.get("ULICE_TEXT");
    String place = r.get("COBCE_TEXT").isBlank() ? r.get("OBEC_TEXT") : r.get("COBCE_TEXT");
    String number = r.get("CDOM");
    if (!r.get("COR").isBlank()) {
      number = number + "/" + r.get("COR");
    }
    String first = (street.isBlank() ? place : street) + (number.isBlank() ? "" : " " + number);
    String second = (r.get("PSC") + " " + r.get("OBEC_TEXT")).trim();
    return second.isEmpty() ? first : first + ", " + second;
  }

  private record Row(List<String> values, Map<String, Integer> idx) {
    String get(String column) {
      Integer i = idx.get(column);
      return i == null || i >= values.size() ? "" : values.get(i).trim();
    }
  }
}
