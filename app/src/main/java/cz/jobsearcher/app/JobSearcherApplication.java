package cz.jobsearcher.app;

import cz.jobsearcher.app.imports.ImportProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties({
  AppProperties.class,
  ImportProperties.class,
  cz.jobsearcher.app.geo.GeoProperties.class
})
public class JobSearcherApplication {
  public static void main(String[] args) {
    SpringApplication.run(JobSearcherApplication.class, args);
  }
}
