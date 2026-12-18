package cz.jobsearcher.store;

import java.util.Map;

/** Rows written (upserted) per table by {@link DataExporter#exportAll}. */
public record ExportReport(Map<String, Long> rows) {}
