package cz.jobsearcher.app.geo;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads WGS84 points from the public CUZK RUIAN ArcGIS service: address points (layer 1, by code)
 * and municipalities (layer 12, polygons reduced to their centroid). One call is one HTTP request;
 * pacing is the caller's.
 */
@Component
public class RuianClient {
  static final String USER_AGENT = "job-searcher-crawler/0.1";
  private static final Pattern CODE = Pattern.compile("[0-9]{1,12}");
  private static final int ADDRESS_LAYER = 1;
  private static final int MUNICIPALITY_LAYER = 12;
  // About 500 m in degrees: the polygons stay small, the centroid is good enough for a map pin.
  private static final String SIMPLIFY = "0.005";

  private final GeoProperties props;
  private final HttpClient http;
  private final JsonMapper json = JsonMapper.builder().build();

  public RuianClient(GeoProperties props) {
    this.props = props;
    this.http =
        HttpClient.newBuilder()
            .connectTimeout(props.connectTimeout())
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
  }

  /** Whether the code can go into a query (digits only; nothing else is ever sent). */
  public static boolean validCode(String code) {
    return code != null && CODE.matcher(code).matches();
  }

  /** Points of the address codes the service knows; unknown codes are missing from the result. */
  public Map<String, double[]> addresses(Collection<String> codes) throws IOException {
    JsonNode root = get(ADDRESS_LAYER, codes, "");
    Map<String, double[]> out = new HashMap<>();
    for (JsonNode f : root.path("features")) {
      JsonNode g = f.path("geometry");
      if (g.path("x").isNumber() && g.path("y").isNumber()) {
        out.put(
            f.path("attributes").path("kod").asString(),
            new double[] {g.path("y").asDouble(), g.path("x").asDouble()});
      }
    }
    return out;
  }

  /** Centroids of the municipalities the service knows. */
  public Map<String, double[]> municipalities(Collection<String> codes) throws IOException {
    JsonNode root = get(MUNICIPALITY_LAYER, codes, "&maxAllowableOffset=" + SIMPLIFY);
    Map<String, double[]> out = new HashMap<>();
    for (JsonNode f : root.path("features")) {
      double[] c = centroid(f.path("geometry").path("rings"));
      if (c != null) {
        out.put(f.path("attributes").path("kod").asString(), c);
      }
    }
    return out;
  }

  private JsonNode get(int layer, Collection<String> codes, String extra) throws IOException {
    for (String c : codes) {
      if (!validCode(c)) {
        throw new IllegalArgumentException("bad code");
      }
    }
    URI uri =
        URI.create(
            props.baseUrl()
                + "/"
                + layer
                + "/query?where=kod+in+("
                + String.join(",", codes)
                + ")&outFields=kod&returnGeometry=true&outSR=4326&f=json"
                + extra);
    HttpRequest request =
        HttpRequest.newBuilder(uri)
            .timeout(props.readTimeout())
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .GET()
            .build();
    try {
      HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() != 200) {
        throw new IOException("RUIAN service answered HTTP " + response.statusCode());
      }
      JsonNode root = json.readTree(response.body());
      if (root.has("error")) {
        throw new IOException("RUIAN service error " + root.path("error").path("code").asInt());
      }
      return root;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException("interrupted", e);
    }
  }

  /** Area centroid of the rings (holes subtract); the plain mean of the vertices if degenerate. */
  static double[] centroid(JsonNode rings) {
    double area = 0;
    double cx = 0;
    double cy = 0;
    double sx = 0;
    double sy = 0;
    int n = 0;
    for (JsonNode ring : rings) {
      for (int i = 0; i + 1 < ring.size(); i++) {
        double x0 = ring.get(i).get(0).asDouble();
        double y0 = ring.get(i).get(1).asDouble();
        double x1 = ring.get(i + 1).get(0).asDouble();
        double y1 = ring.get(i + 1).get(1).asDouble();
        double cross = x0 * y1 - x1 * y0;
        area += cross;
        cx += (x0 + x1) * cross;
        cy += (y0 + y1) * cross;
        sx += x0;
        sy += y0;
        n++;
      }
    }
    if (n == 0) {
      return null;
    }
    if (Math.abs(area) < 1e-12) {
      return new double[] {sy / n, sx / n};
    }
    return new double[] {cy / (3 * area), cx / (3 * area)};
  }
}
