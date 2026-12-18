package cz.jobsearcher.app.ui;

import java.time.Instant;

/**
 * The browser's previous visit (null for a first visit).
 *
 * @param previous start of the previous visit
 */
record Visit(Instant previous) {}
