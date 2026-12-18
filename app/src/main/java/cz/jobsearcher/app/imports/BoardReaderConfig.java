package cz.jobsearcher.app.imports;

import cz.jobsearcher.boards.BoardReader;
import java.util.List;
import java.util.ServiceLoader;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The board readers installed in the classpath, found with {@link ServiceLoader}. */
@Configuration(proxyBeanMethods = false)
class BoardReaderConfig {

  @Bean
  List<BoardReader> boardReaders() {
    return ServiceLoader.load(BoardReader.class).stream().map(ServiceLoader.Provider::get).toList();
  }
}
