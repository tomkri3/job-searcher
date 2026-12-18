package cz.jobsearcher.app.imports;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * The nightly trigger. Exists only when {@code jobsearcher.import.enabled=true}: otherwise no
 * scheduling infrastructure is even created.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "jobsearcher.import.enabled", havingValue = "true")
@EnableScheduling
class ImportScheduler {
  private final ImportService service;

  ImportScheduler(ImportService service) {
    this.service = service;
  }

  @Scheduled(cron = "${jobsearcher.import.cron}", zone = "Europe/Prague")
  void nightly() {
    service.run("schedule");
  }
}
