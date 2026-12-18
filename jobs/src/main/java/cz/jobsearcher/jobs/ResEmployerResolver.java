package cz.jobsearcher.jobs;

import cz.jobsearcher.companies.Company;
import cz.jobsearcher.companies.CompanyFilter;
import cz.jobsearcher.companies.ResReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The offline way (model validation on a PC): unknown employers are taken from a local ČSÚ RES CSV
 * and inserted as {@code job_ad_employer}. Employers missing from the file stay unknown.
 */
public final class ResEmployerResolver implements EmployerResolver {
  private static final Logger LOG = LoggerFactory.getLogger(ResEmployerResolver.class);

  private final DataSource ds;
  private final Path resCsv;

  /**
   * @param resCsv the register; null or missing means nothing is resolved
   */
  public ResEmployerResolver(DataSource ds, Path resCsv) {
    this.ds = ds;
    this.resCsv = resCsv;
  }

  @Override
  public void resolve(Map<String, String> unknown, LoadStats stats) throws SQLException {
    if (resCsv == null || !Files.isRegularFile(resCsv) || unknown.isEmpty()) {
      return;
    }
    Map<String, Company> res = new HashMap<>();
    ResReader.read(
        resCsv,
        new CompanyFilter(Set.of(), Set.of(), Set.of(), 0, true, false),
        c -> {
          if (unknown.containsKey(c.ico())) {
            res.putIfAbsent(c.ico(), c);
          }
        });
    LOG.info("RES: {} of {} unknown employers found", res.size(), unknown.size());
    List<Company> add = new ArrayList<>(res.values());
    try (Connection c = ds.getConnection()) {
      c.setAutoCommit(false);
      JobModelLoader.insertCompanies(c, add, "job_ad_employer", false);
      c.commit();
    }
    stats.employersAdded += add.size();
  }
}
