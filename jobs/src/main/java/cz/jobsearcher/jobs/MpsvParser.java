package cz.jobsearcher.jobs;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** Streams {@code {"polozky":[...]}} one ad at a time; memory stays at one ad. */
public final class MpsvParser {
  private static final ObjectMapper MAPPER = JsonMapper.builder().build();

  private MpsvParser() {}

  /** Passes every element of the top-level {@code polozky} array to the sink; returns the count. */
  public static long parse(Path file, Consumer<JsonNode> sink) {
    long n = 0;
    try (InputStream in = Files.newInputStream(file);
        JsonParser p = MAPPER.createParser(in)) {
      if (p.nextToken() != JsonToken.START_OBJECT) {
        throw new IllegalArgumentException("not a JSON object: " + file.getFileName());
      }
      while (p.nextToken() == JsonToken.PROPERTY_NAME) {
        String name = p.currentName();
        JsonToken value = p.nextToken();
        if ("polozky".equals(name) && value == JsonToken.START_ARRAY) {
          while (p.nextToken() != JsonToken.END_ARRAY) {
            JsonNode node = p.readValueAsTree();
            sink.accept(node);
            n++;
          }
        } else {
          p.skipChildren();
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return n;
  }
}
