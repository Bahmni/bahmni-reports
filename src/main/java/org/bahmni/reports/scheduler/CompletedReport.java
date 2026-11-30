package org.bahmni.reports.scheduler;

/**
 * A scheduled report that has finished and whose file is on the server, ready to download.
 * Carries only what a download needs, so callers do not depend on the persistence entity.
 */
public record CompletedReport(String id, String fileName, String format, String filePath) {


}
