package cz.jobsearcher.poc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PocConfigTest {
  @TempDir Path dir;

  @Test
  void envVarWinsOverDotenv() throws Exception {
    Path env = dir.resolve(".env");
    Files.writeString(env, "BRAVE_API_KEY=from-file\n");
    assertThat(PocConfig.resolveApiKey(Map.of("BRAVE_API_KEY", "from-env"), env))
        .contains("from-env");
  }

  @Test
  void dotenvUsedWhenNoEnvVar() throws Exception {
    Path env = dir.resolve(".env");
    Files.writeString(env, "# c\nOTHER=x\nexport BRAVE_API_KEY=\"quoted\"\n");
    assertThat(PocConfig.resolveApiKey(Map.of(), env)).contains("quoted");
    assertThat(PocConfig.resolveApiKey(Map.of("BRAVE_API_KEY", " "), env)).contains("quoted");
  }

  @Test
  void missingKeyGivesEmpty() throws Exception {
    assertThat(PocConfig.resolveApiKey(Map.of(), dir.resolve("none"))).isEmpty();
    Path env = dir.resolve(".env");
    Files.writeString(env, "BRAVE_API_KEY=\nOTHER=1\n");
    assertThat(PocConfig.resolveApiKey(Map.of(), env)).isEmpty();
  }

  @Test
  void propertiesParsedWithDefaults() {
    var p = new Properties();
    p.setProperty("filter.districts", "CZ1, CZ2");
    p.setProperty("filter.municipalityNames", "A ,B");
    PocConfig c = PocConfig.fromProperties(p);
    assertThat(c.districts()).containsExactly("CZ1", "CZ2");
    assertThat(c.municipalityNames()).containsExactly("A", "B");
    assertThat(PocMain.liveSearchBudget(java.util.List.of("match", "--sample"))).isZero();
    assertThat(PocMain.liveSearchBudget(java.util.List.of("--live-search-budget", "60")))
        .isEqualTo(60);
    assertThat(c.sampleSize()).isEqualTo(100);
    assertThat(c.matchConcurrency()).isEqualTo(4);
    assertThat(c.dataDir()).isEqualTo(Path.of("data"));
  }

  @Test
  void missingConfigFileFailsClearly() {
    assertThatThrownBy(() -> PocConfig.load(dir.resolve("nope.properties")))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("example");
  }
}
