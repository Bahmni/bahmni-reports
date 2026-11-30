package org.bahmni.reports.web;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.bahmni.reports.BahmniReportsProperties;
import org.bahmni.reports.filter.JasperResponseConverter;
import org.bahmni.reports.model.AllDatasources;
import org.bahmni.reports.persistence.ScheduledReport;
import org.bahmni.reports.scheduler.CompletedReport;
import org.bahmni.reports.scheduler.ReportFileMissingException;
import org.bahmni.reports.scheduler.ReportNotFoundException;
import org.bahmni.reports.scheduler.ReportNotReadyException;
import org.bahmni.reports.scheduler.ReportsScheduler;
import org.bahmni.reports.web.security.OpenMRSAuthenticator;
import org.bahmni.reports.web.security.ReportAuthorization;
import org.bahmni.webclients.HttpClient;
import org.bahmni.webclients.WebClientsException;
import org.quartz.SchedulerException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.text.ParseException;
import java.util.List;
import java.util.stream.Collectors;

@RestController
public class MainReportController {

    private static final Logger logger = LogManager.getLogger(MainReportController.class);
    private JasperResponseConverter converter;
    private BahmniReportsProperties bahmniReportsProperties;
    private AllDatasources allDatasources;
    private HttpClient httpClient;
    private ReportsScheduler reportsScheduler;
    private OpenMRSAuthenticator openMRSAuthenticator;

    @Autowired
    public MainReportController(JasperResponseConverter converter,
                                BahmniReportsProperties bahmniReportsProperties,
                                AllDatasources allDatasources, HttpClient httpClient,
                                ReportsScheduler reportsScheduler, OpenMRSAuthenticator openMRSAuthenticator) {
        this.converter = converter;
        this.bahmniReportsProperties = bahmniReportsProperties;
        this.allDatasources = allDatasources;
        this.httpClient = httpClient;
        this.reportsScheduler = reportsScheduler;
        this.openMRSAuthenticator = openMRSAuthenticator;
    }

    @RequestMapping(value = "/report", method = RequestMethod.GET)
    public void getReport(ReportParams reportParams, HttpServletResponse response, HttpServletRequest request) {
        try {
            ReportAuthorization reportAuthorization = new ReportAuthorization(request, openMRSAuthenticator,
                    bahmniReportsProperties, httpClient);
            if (!reportAuthorization.hasPrivilege(reportParams.getName())) {
                response.sendError(HttpServletResponse.SC_BAD_REQUEST,
                        "Privileges is required to access report");
                return;
            }
            converter.applyHttpHeaders(reportParams.getResponseType(), response, reportParams.getName());
            ReportGenerator reportGenerator = new ReportGenerator(reportParams, response.getOutputStream(), allDatasources,
                    bahmniReportsProperties, httpClient, converter);
            reportGenerator.invoke();
        } catch (Throwable e) {
            catchBlock(response, e);
        }
    }

    @RequestMapping(value = "/schedule", method = RequestMethod.GET)
    public void schedule(ReportParams reportParams, HttpServletResponse response) {
        try {
            reportsScheduler.schedule(reportParams);
        } catch (ParseException | UnsupportedEncodingException e) {
            catchBlock(response, e);
        } catch (SchedulerException e) {
            logger.error("Scheduling report failed", e);
            e.printStackTrace();
            response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
        }
    }

    @RequestMapping(value = "/getReports", method = RequestMethod.GET)
    public List<ScheduledReport> getReports(@RequestParam(name = "user") String user, HttpServletRequest request) {
        List<ScheduledReport> reports = reportsScheduler.getReports(user);
        ReportAuthorization reportAuthorization = new ReportAuthorization(request, openMRSAuthenticator,
                bahmniReportsProperties, httpClient);
        return reports.stream().filter(report -> {
            try {
                return reportAuthorization.hasPrivilege(report.getName());
            } catch (Exception e) {
                return true;
            }
        }).collect(Collectors.toList());
    }

    @RequestMapping(value = "/download/{id}", method = RequestMethod.GET)
    @ResponseBody
    public ResponseEntity<FileSystemResource> getScheduledReport(@PathVariable("id") String id, HttpServletResponse httpServletResponse) {
        // A missing or unready report throws one of the exceptions handled below, which turn into the error response. This happens before any header is set, so a failed download
        // never sends Content-Disposition.
        CompletedReport completedReport = reportsScheduler.getCompletedReport(id);
        // The stored file name already has the extension; applyHttpHeaders adds it again.
        String downloadName = JasperResponseConverter.stripFileExtension(completedReport.fileName(),
                completedReport.format());
        converter.applyHttpHeaders(completedReport.format(), httpServletResponse, downloadName);
        // Content-Type goes in the ResponseEntity, not only on the servlet response: Tomcat's getHeader()
        // does not return a Content-Type set with setContentType(), so Spring would negotiate its own.
        ResponseEntity.BodyBuilder response = ResponseEntity.ok();
        String contentType = JasperResponseConverter.getContentType(completedReport.format());
        if (contentType != null) {
            response.contentType(MediaType.parseMediaType(contentType));
        }
        return response.body(new FileSystemResource(completedReport.filePath()));
    }

    // Applies to every endpoint in this controller. Exceptions that an endpoint catches itself,
    // such as the privilege check in /report, do not reach this handler.
    @ExceptionHandler(ReportNotFoundException.class)
    public void handleReportNotFound(ReportNotFoundException e, HttpServletResponse response) throws IOException {
        response.sendError(HttpServletResponse.SC_NOT_FOUND, "Report not found");
    }

    @ExceptionHandler(ReportNotReadyException.class)
    public void handleReportNotReady(ReportNotReadyException e, HttpServletResponse response) throws IOException {
        response.sendError(HttpServletResponse.SC_CONFLICT, "Report is not ready for download");
    }

    @ExceptionHandler(ReportFileMissingException.class)
    public void handleReportFileMissing(ReportFileMissingException e, HttpServletResponse response) throws IOException {
        response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Report file is missing on the server");
    }

    // Applies to every endpoint in this controller that does not catch database errors itself, so those
    // now return 503 instead of the default 500.
    @ExceptionHandler(DataAccessException.class)
    public void handleDataAccessException(DataAccessException e, HttpServletResponse response) throws IOException {
        logger.error("Database access failed", e);
        response.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE, "Database is unavailable, please try again later");
    }

    @RequestMapping(value = "/delete/{id}", method = RequestMethod.GET)
    public void delete(@PathVariable("id") String id, HttpServletResponse httpServletResponse) {
        try {
            reportsScheduler.deleteScheduledReport(id);
            httpServletResponse.setStatus(200);
        } catch (Throwable e) {
            logger.error("Deleting report failed", e);
            httpServletResponse.setStatus(500);
        }
    }

    private static void catchBlock(HttpServletResponse response, Throwable e) {
        response.reset();
        e.printStackTrace();
        logger.error("Error running report", e);
        try {
            String errorMessage = e.getMessage();
            String content = "Incorrect Configuration " + errorMessage + "";
            if( e instanceof WebClientsException) {
                content = "<h3>" + errorMessage + "</h3>";
            }
            response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR, content);
        } catch (IOException e1) {
            e1.printStackTrace();
        }
    }
}
