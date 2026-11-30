package org.bahmni.reports.scheduler;

/** The report is Completed, but its file is not on the server. */
public class ReportFileMissingException extends RuntimeException {
    public ReportFileMissingException() {
        super("Report file is missing on the server");
    }
}
