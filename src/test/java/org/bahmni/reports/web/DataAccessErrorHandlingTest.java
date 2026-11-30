package org.bahmni.reports.web;

import org.bahmni.reports.BahmniReportsProperties;
import org.bahmni.reports.filter.JasperResponseConverter;
import org.bahmni.reports.model.AllDatasources;
import org.bahmni.reports.scheduler.ReportsScheduler;
import org.bahmni.reports.web.security.OpenMRSAuthenticator;
import org.bahmni.webclients.HttpClient;
import org.junit.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

// Behaviour outside the download endpoint that is affected by the controller's DataAccessException handler (BAH-5317).
// /getReports and /schedule have no try/catch for database errors, so they now return 503 instead of the default 500.
public class DataAccessErrorHandlingTest {

    private final ReportsScheduler reportsScheduler = mock(ReportsScheduler.class);

    private MockMvc mockMvc() {
        MainReportController controller = new MainReportController(new JasperResponseConverter(),
                mock(BahmniReportsProperties.class), mock(AllDatasources.class), mock(HttpClient.class),
                reportsScheduler, mock(OpenMRSAuthenticator.class));
        return MockMvcBuilders.standaloneSetup(controller).build();
    }

    // The download endpoint reports a lookup failure the same way as the other endpoints.
    @Test
    public void downloadReturnsServiceUnavailableWhenDatabaseFails() throws Exception {
        when(reportsScheduler.getCompletedReport("id-1"))
                .thenThrow(new DataAccessResourceFailureException("db down"));

        MockHttpServletResponse response = mockMvc().perform(get("/download/id-1"))
                .andReturn().getResponse();

        assertEquals(503, response.getStatus());
        assertEquals("Database is unavailable, please try again later", response.getErrorMessage());
    }

    @Test
    public void getReportsReturnsServiceUnavailableWhenDatabaseFails() throws Exception {
        when(reportsScheduler.getReports("superman"))
                .thenThrow(new DataAccessResourceFailureException("db down"));

        MockHttpServletResponse response = mockMvc().perform(get("/getReports").param("user", "superman"))
                .andReturn().getResponse();

        assertEquals(503, response.getStatus());
        assertEquals("Database is unavailable, please try again later", response.getErrorMessage());
    }

    @Test
    public void scheduleReturnsServiceUnavailableWhenDatabaseFails() throws Exception {
        doThrow(new DataAccessResourceFailureException("db down")).when(reportsScheduler).schedule(any());

        MockHttpServletResponse response = mockMvc().perform(get("/schedule"))
                .andReturn().getResponse();

        assertEquals(503, response.getStatus());
        assertEquals("Database is unavailable, please try again later", response.getErrorMessage());
    }
}
