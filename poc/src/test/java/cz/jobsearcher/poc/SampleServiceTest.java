package cz.jobsearcher.poc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cz.jobsearcher.companies.Company;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SampleServiceTest {
  @TempDir Path dir;

  private static List<Company> companies(int n) {
    var l = new ArrayList<Company>();
    for (int i = 0; i < n; i++) {
      l.add(
          new Company(
              String.format("%08d", i),
              "Firma, \"" + i + "\"",
              "112",
              "s.r.o.",
              i % 5 == 0,
              "130",
              6,
              9,
              "",
              "",
              "",
              "",
              "Ulice " + i,
              "",
              ""));
    }
    return l;
  }

  @Test
  void sameSeedSameSampleRegardlessOfInputOrder() {
    var all = companies(300);
    var shuffled = new ArrayList<>(all);
    Collections.shuffle(shuffled, new java.util.Random(5));
    var a = SampleService.draw(all, 50, 42);
    assertThat(a).hasSize(50).isEqualTo(SampleService.draw(all, 50, 42));
    assertThat(SampleService.draw(shuffled, 50, 42)).isEqualTo(a);
    assertThat(SampleService.draw(all, 50, 43)).isNotEqualTo(a);
    assertThat(SampleService.draw(all, 1000, 1)).hasSize(300);
  }

  @Test
  void refusesToOverwriteUnlessForced() throws Exception {
    Path f = dir.resolve("sample.csv");
    SampleService.ensureWritable(f, false);
    Files.writeString(f, "x");
    assertThatThrownBy(() -> SampleService.ensureWritable(f, false))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("--force");
    SampleService.ensureWritable(f, true);
  }

  @Test
  void writesAndReadsBothFilesWithoutLeakingPipelineOutput() throws Exception {
    var rows = companies(3).stream().map(c -> SampleService.toRow(c, Optional.empty())).toList();
    Path s = dir.resolve("sample.csv");
    Path l = dir.resolve("label.csv");
    SampleService.write(s, l, rows);
    assertThat(SampleService.read(s)).isEqualTo(rows);
    assertThat(SampleService.read(s).get(0).resName()).isEqualTo("Firma, \"0\"");
    String label = Files.readString(l);
    assertThat(label.lines().findFirst().get())
        .isEqualTo("ico,name,address,true_website,truth_status,truth_evidence_url,truth_notes");
    assertThat(label).doesNotContain("natural").doesNotContain("band");
  }

  @Test
  void truthMergesFromSampleAndLabellingFile() throws Exception {
    Path s = dir.resolve("sample.csv");
    Path l = dir.resolve("label.csv");
    Files.writeString(s, "ico,true_website,truth_status\n1,a.cz,found\n2,,\n3,,\n4,,\n");
    Files.writeString(
        l, "ico,name,true_website,truth_status\n1,x,other.cz,found\n2,x,,none\n3,x,c.cz,\n4,x,,\n");
    var t = Truth.load(s, l);
    assertThat(t.get("1").website()).isEqualTo("a.cz");
    assertThat(t.get("2").status()).isEqualTo(Truth.Status.NONE);
    assertThat(t.get("3").status()).isEqualTo(Truth.Status.FOUND);
    assertThat(t).doesNotContainKey("4");
  }

  @Test
  void truthMergesPartFiles() throws Exception {
    Path s = dir.resolve("sample.csv");
    Files.writeString(s, "ico,true_website,truth_status\n1,,\n2,,\n3,,\n");
    String header = "ico,name,address,true_website,truth_status,truth_evidence_url,truth_notes\n";
    Files.writeString(
        dir.resolve("truth-part1.csv"), header + "1,x,y,a.cz,found,,\n2,x,y,,unsure,,\n");
    Files.writeString(dir.resolve("truth-part2.csv"), header + "3,x,y,,none,,\n");
    var t = Truth.load(s, dir.resolve("sample-for-labelling.csv"));
    assertThat(t).hasSize(3);
    assertThat(t.get("1").website()).isEqualTo("a.cz");
    assertThat(t.get("2").status()).isEqualTo(Truth.Status.UNSURE);
    assertThat(t.get("3").status()).isEqualTo(Truth.Status.NONE);
  }
}
