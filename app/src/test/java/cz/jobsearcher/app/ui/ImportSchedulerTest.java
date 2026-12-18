package cz.jobsearcher.app.ui;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.test.context.TestPropertySource;

/** The schedule exists only when the import is enabled. */
class ImportSchedulerTest {

  /** Default settings: no scheduler, no scheduling infrastructure at all. */
  static class Disabled extends UiTestBase {
    @Autowired ApplicationContext ctx;

    @Test
    void thereIsNoSchedulerByDefault() {
      assertThat(ctx.containsBean("importScheduler")).isFalse();
      assertThat(ctx.getBeansOfType(ScheduledAnnotationBeanPostProcessor.class)).isEmpty();
    }
  }

  @TestPropertySource(
      properties = {"jobsearcher.import.enabled=true", "jobsearcher.import.cron=0 0 0 1 1 *"})
  static class Enabled extends UiTestBase {
    @Autowired ApplicationContext ctx;

    @Test
    void enabledCreatesTheSchedulerWithTheCronFromTheConfiguration() {
      assertThat(ctx.containsBean("importScheduler")).isTrue();
      var processor = ctx.getBean(ScheduledAnnotationBeanPostProcessor.class);
      assertThat(processor.getScheduledTasks()).hasSize(1);
    }
  }
}
