package cz.jobsearcher.poc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cz.jobsearcher.websites.SearchHit;
import cz.jobsearcher.websites.SearchProvider;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class BudgetedSearchProviderTest {

  private static final class Fake implements SearchProvider {
    final List<String> calls = new ArrayList<>();

    @Override
    public String name() {
      return "fake";
    }

    @Override
    public List<SearchHit> search(String query) {
      calls.add(query);
      return List.of();
    }
  }

  @Test
  void stopsCallingDelegateWhenBudgetUsed() {
    var fake = new Fake();
    var b = new BudgetedSearchProvider(fake, 2);
    assertThat(b.name()).isEqualTo("fake");
    b.search("a");
    b.search("b");
    assertThat(b.consumeSkipped()).isFalse();
    assertThatThrownBy(() -> b.search("c"))
        .isInstanceOf(BudgetedSearchProvider.BudgetExhaustedException.class);
    assertThatThrownBy(() -> b.search("d"))
        .isInstanceOf(cz.jobsearcher.websites.SearchException.class);
    assertThat(fake.calls).containsExactly("a", "b");
    assertThat(b.used()).isEqualTo(2);
    assertThat(b.consumeSkipped()).isTrue();
    assertThat(b.consumeSkipped()).isFalse();
  }

  @Test
  void zeroBudgetNeverCalls() {
    var fake = new Fake();
    var b = new BudgetedSearchProvider(fake, 0);
    assertThatThrownBy(() -> b.search("a")).isInstanceOf(RuntimeException.class);
    assertThat(fake.calls).isEmpty();
  }

  @Test
  void stopsAfterRepeatedFailures() {
    int[] calls = {0};
    SearchProvider failing =
        new SearchProvider() {
          public String name() {
            return "f";
          }

          public List<SearchHit> search(String q) {
            calls[0]++;
            throw new cz.jobsearcher.websites.SearchException("HTTP 422");
          }
        };
    var b = new BudgetedSearchProvider(failing, 50);
    for (int i = 0; i < 10; i++) {
      try {
        b.search("q" + i);
      } catch (cz.jobsearcher.websites.SearchException expected) {
        // expected
      }
    }
    assertThat(calls[0]).isEqualTo(3);
    assertThat(b.used()).isEqualTo(3);
  }
}
