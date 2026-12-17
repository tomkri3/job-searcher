package cz.jobsearcher.app;

import cz.jobsearcher.store.DataExporter;
import javax.sql.DataSource;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Applies the Flyway migrations of the store module at startup (one way only: spring's own Flyway
 * integration is not on the classpath). The app connects as the role that owns the schema.
 */
@Component
class SchemaMigrator {
  SchemaMigrator(DataSource ds) {
    DataExporter.migrate(ds);
    LoggerFactory.getLogger(SchemaMigrator.class).info("database schema is up to date");
  }
}
