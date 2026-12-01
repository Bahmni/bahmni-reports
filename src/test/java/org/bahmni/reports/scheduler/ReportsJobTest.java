package org.bahmni.reports.scheduler;

import org.bahmni.reports.web.ReportParams;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameters;

import java.util.Arrays;
import java.util.Collection;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

// The stored name is what the download endpoint later reads, so it must have exactly one extension for each
// format and no spaces or slashes.
@RunWith(Parameterized.class)
public class ReportsJobTest {

    private final String responseType;
    private final String extension;

    public ReportsJobTest(String responseType, String extension) {
        this.responseType = responseType;
        this.extension = extension;
    }

    @Parameters(name = "{0} -> {1}")
    public static Collection<Object[]> formats() {
        return Arrays.asList(new Object[][]{
                {"application/pdf", ".pdf"},
                {"application/vnd.ms-excel", ".xlsx"},
                {"application/vnd.ms-excel-custom", ".xls"},
                {"text/csv", ".csv"},
                {"application/vnd.oasis.opendocument.spreadsheet", ".ods"},
        });
    }

    @Test
    public void storedFileNameHasSingleExtensionAndNoSpacesOrSlashes() throws Exception {
        ReportParams reportParams = new ReportParams();
        reportParams.setName("Visit Report/Summary");
        reportParams.setResponseType(responseType);
        ReportsJob job = new ReportsJob();
        job.setReportParams(reportParams);

        String storedFileName = job.generateFileName();

        assertTrue(storedFileName, storedFileName.endsWith(extension));
        assertFalse(storedFileName, storedFileName.endsWith(extension + extension));
        assertTrue(storedFileName, storedFileName.startsWith("Visit_Report_Summary-"));
        assertFalse(storedFileName, storedFileName.contains(" ") || storedFileName.contains("/"));
    }
}
