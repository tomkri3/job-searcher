package cz.jobsearcher.store;

import java.nio.file.Path;
import org.postgresql.ds.PGSimpleDataSource;

/**
 * Command line: {@code ExportMain --data data --jdbc-url
 * jdbc:postgresql://127.0.0.1:25433/jobsearcher --user jobsearcher_app [--verify-only]}. The
 * password is read from the environment variable {@code JOBSEARCHER_DB_PASSWORD} and never printed.
 * Exit code 1 when verification fails.
 *
 * <p>Client of the app (see {@link BundleClient}): {@code upload --url <base> --data data} and
 * {@code download --url <base> --out <dir>}, token in env {@code JOBSEARCHER_API_TOKEN} or {@code
 * .env}.
 */
public final class ExportMain {
  private ExportMain() {}

  public static void main(String[] args) {
    if (args.length > 0 && (args[0].equals("upload") || args[0].equals("download"))) {
      System.exit(BundleClient.run(args, System.out, System.err));
    }
    String data = "data";
    String url = null;
    String user = null;
    boolean verifyOnly = false;
    for (int i = 0; i < args.length; i++) {
      switch (args[i]) {
        case "--data" -> data = args[++i];
        case "--jdbc-url" -> url = args[++i];
        case "--user" -> user = args[++i];
        case "--verify-only" -> verifyOnly = true;
        default -> {
          System.err.println("unknown argument " + args[i]);
          System.exit(2);
        }
      }
    }
    String password = System.getenv("JOBSEARCHER_DB_PASSWORD");
    if (url == null || user == null || password == null || password.isEmpty()) {
      System.err.println(
          "usage: ExportMain --data <dir> --jdbc-url <url> --user <role> [--verify-only]"
              + " (password in env JOBSEARCHER_DB_PASSWORD)");
      System.exit(2);
    }
    var ds = new PGSimpleDataSource();
    ds.setUrl(url);
    ds.setUser(user);
    ds.setPassword(password);
    ds.setReWriteBatchedInserts(true);
    Path dir = Path.of(data);
    if (!verifyOnly) {
      var report = DataExporter.exportAll(dir, ds);
      report.rows().forEach((t, n) -> System.out.printf("export %-18s %d%n", t, n));
    }
    var v = DataExporter.verify(dir, ds);
    v.fileCounts()
        .forEach((t, n) ->
            System.out.printf("verify %-18s files=%d db=%d%n", t, n, v.dbCounts().get(t)));
    if (v.ok()) {
      System.out.println("verify OK");
    } else {
      v.mismatches().forEach(m -> System.out.println("MISMATCH " + m));
      System.exit(1);
    }
  }
}
