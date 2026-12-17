package cz.jobsearcher.sources;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RegisterWebsitesTest {

  @Test
  void normalizesWebsites() {
    assertThat(RegisterWebsites.normalizeWebsites("http://WWW.Example.cz/path?x=1"))
        .containsExactly("example.cz");
    assertThat(RegisterWebsites.normalizeWebsites("www.a.cz, https://b.cz:8080/ ; a.cz"))
        .containsExactly("a.cz", "b.cz");
    assertThat(RegisterWebsites.normalizeWebsites("není, -, ")).isEmpty();
    assertThat(RegisterWebsites.normalizeWebsites(null)).isEmpty();
  }

  @Test
  void loadsNrpzsStyleCsvInWindows1250(@TempDir Path dir) throws IOException {
    String csv =
        "\"Id\";\"NazevCely\";\"PoskytovatelWeb\";\"Ico\"\n"
            + "1;\"Ordinace \"\"Žluťoučký\"\"\nkůň\";\"www.kun.cz\";\"123456\"\n"
            + "2;\"B\";\"\";\"00000001\"\n"
            + "3;\"C\";\"http://kun.cz\";\"00123456\"\n"
            + "4;\"D\";\"x.cz\";\"\"\n";
    Path f = dir.resolve("e.csv");
    Files.write(f, csv.getBytes(Charset.forName("windows-1250")));
    Map<String, List<String>> m = RegisterWebsites.loadNrpzs(f);
    assertThat(m).containsOnlyKeys("00123456");
    assertThat(m.get("00123456")).containsExactly("kun.cz");
  }
}
