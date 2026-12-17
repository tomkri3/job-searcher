package cz.jobsearcher.companies;

import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.List;

/** Minimal streaming CSV reader: quoted fields, commas and newlines inside quotes, "" escapes. */
final class CsvReader {

  private final Reader in;
  private int pushback = -2;

  CsvReader(Reader in) {
    this.in = in;
  }

  /** Next record, or null at end of input. Blank lines are skipped. */
  List<String> next() throws IOException {
    var fields = new ArrayList<String>();
    var sb = new StringBuilder();
    boolean inQuotes = false;
    boolean any = false;
    int c;
    while ((c = read()) != -1) {
      any = true;
      if (inQuotes) {
        if (c == '"') {
          int n = read();
          if (n == '"') {
            sb.append('"');
          } else {
            inQuotes = false;
            pushback = n;
          }
        } else {
          sb.append((char) c);
        }
      } else if (c == '"') {
        inQuotes = true;
      } else if (c == ',') {
        fields.add(sb.toString());
        sb.setLength(0);
      } else if (c == '\n' || c == '\r') {
        if (c == '\r') {
          int n = read();
          if (n != '\n') {
            pushback = n;
          }
        }
        if (fields.isEmpty() && sb.isEmpty()) {
          any = false;
          continue;
        }
        break;
      } else {
        sb.append((char) c);
      }
    }
    if (!any || (c == -1 && fields.isEmpty() && sb.isEmpty())) {
      return null;
    }
    fields.add(sb.toString());
    return fields;
  }

  private int read() throws IOException {
    if (pushback != -2) {
      int p = pushback;
      pushback = -2;
      return p;
    }
    return in.read();
  }
}
