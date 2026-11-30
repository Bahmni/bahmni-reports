package org.bahmni.reports.scheduler;

/** No scheduled report exists for the requested id. */
public class ReportNotFoundException extends RuntimeException {
    public ReportNotFoundException() {
        super("Report not found");
    }
}
