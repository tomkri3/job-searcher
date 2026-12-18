package cz.jobsearcher.app.ui;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class ClockConfig {
  /** The clock of the UI; its zone is the zone of every displayed date. */
  @Bean
  Clock clock() {
    return Clock.system(ZoneId.of("Europe/Prague"));
  }
}
