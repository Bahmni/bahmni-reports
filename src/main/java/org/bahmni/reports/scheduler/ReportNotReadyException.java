package org.bahmni.reports.scheduler;

/** The scheduled report exists but is not Completed, so it cannot be downloaded yet. */
public class ReportNotReadyException extends RuntimeException {
    public ReportNotReadyException(String status) {
        super("Report is not ready for download: " + status);
    }
}
