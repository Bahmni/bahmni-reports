package org.bahmni.reports.builder;

import org.bahmni.reports.BahmniReportsProperties;
import org.bahmni.reports.filter.JasperResponseConverter;
import org.bahmni.reports.model.AllDatasources;
import org.bahmni.reports.scheduler.ReportsScheduler;
import org.bahmni.reports.web.MainReportController;
import org.bahmni.reports.web.security.OpenMRSAuthenticator;
import org.bahmni.reports.web.security.Privileges;
import org.bahmni.webclients.HttpClient;
import org.springframework.http.ResponseEntity;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/*
 * MainReportController takes six collaborators, and three different test classes
 * (MainReportControllerTest, MainReportControllerEmbeddedTomcatTest, and BaseIntegrationTest)
 * each built their own copy of that wiring plus the "user has these privileges" stubbing.
 * BaseIntegrationTest's copy is left alone: it wires a real JDBC connection, a file-backed
 * config, and @InjectMocks against a full OpenMRS context, none of which belongs in a plain
 * Mockito fixture. The other two shared the exact same six mocks and constructor call, which
 * is what this centralises.
 */
public class MainReportControllerFixture {

    public final JasperResponseConverter converter = mock(JasperResponseConverter.class);
    public final BahmniReportsProperties bahmniReportsProperties = mock(BahmniReportsProperties.class);
    public final AllDatasources allDatasources = mock(AllDatasources.class);
    public final HttpClient httpClient = mock(HttpClient.class);
    public final ReportsScheduler reportsScheduler = mock(ReportsScheduler.class);
    public final OpenMRSAuthenticator openMRSAuthenticator = mock(OpenMRSAuthenticator.class);

    public MainReportController buildController() {
        return new MainReportController(converter, bahmniReportsProperties, allDatasources,
                httpClient, reportsScheduler, openMRSAuthenticator);
    }

    public void givenUserHasPrivileges(String sessionId, String... privilegeNames) throws IllegalAccessException {
        Privileges privileges = new Privileges();
        for (String name : privilegeNames) {
            privileges.add(new PrivilegeBuilder().withName(name).build());
        }
        when(openMRSAuthenticator.callOpenMRS(sessionId)).thenReturn(ResponseEntity.ok(privileges));
    }
}
