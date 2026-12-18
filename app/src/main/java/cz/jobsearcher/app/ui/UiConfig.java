package cz.jobsearcher.app.ui;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
class UiConfig implements WebMvcConfigurer {
  private final VisitInterceptor visits;

  UiConfig(VisitInterceptor visits) {
    this.visits = visits;
  }

  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    registry
        .addInterceptor(visits)
        .addPathPatterns(
            "/", "/ulozene", "/odpovezeno", "/skryte", "/nabidka/*", "/mapa", "/mapa/data");
  }
}
