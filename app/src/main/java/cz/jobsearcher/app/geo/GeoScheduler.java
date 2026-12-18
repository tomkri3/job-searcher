package cz.jobsearcher.app.geo;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** The daily geocoder trigger; exists only when the import is enabled. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "jobsearcher.import.enabled", havingValue = "true")
@EnableScheduling
class GeoScheduler {
  private final GeoService service;

  GeoScheduler(GeoService service) {
    this.service = service;
  }

  @Scheduled(cron = "${jobsearcher.geo.cron:0 15 6 * * *}", zone = "Europe/Prague")
  void daily() {
    service.run();
  }
}
