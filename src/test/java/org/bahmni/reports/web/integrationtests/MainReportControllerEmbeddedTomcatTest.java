package org.bahmni.reports.web.integrationtests;

import org.apache.catalina.Context;
import org.apache.catalina.LifecycleException;
import org.apache.catalina.Wrapper;
import org.apache.catalina.startup.Tomcat;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.util.EntityUtils;
import org.bahmni.reports.builder.MainReportControllerFixture;
import org.bahmni.reports.web.MainReportController;
import org.bahmni.reports.web.ReportParams;
import org.bahmni.reports.web.security.AuthenticationFilter;
import org.bahmni.reports.web.security.AuthenticationResponse;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurerAdapter;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import java.io.File;
import java.io.IOException;
import java.net.URI;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/*
 * BAH-5100 QA feedback: the production API was reported to always return 200 for a report
 * request denied for lack of privilege. This test's job is to verify getReport()'s denial path
 * against a real servlet container rather than MockHttpServletResponse, because the two behave
 * differently at the point that matters here: MockHttpServletResponse.sendError() commits the
 * response synchronously, while the real container's
 * org.apache.catalina.connector.Response.sendError() only clears the buffer and marks the
 * response "suspended" (later writes become silent no-ops rather than throwing) -- the actual
 * status that reaches the client is decided afterwards by the host pipeline. A mock-only test
 * cannot observe that difference at all.
 *
 * Lives in web.integrationtests rather than report.integrationtests (where BaseIntegrationTest
 * and its subclasses live): that package's base class wires a real MySQL-backed OpenMRS context
 * via Testcontainers and a full report-rendering pipeline, none of which this needs -- the
 * denial path returns before any datasource is touched. This is a parallel, lighter-weight
 * convention for the same idea (a test that exercises more than a single class via mocks), not a
 * replacement for it.
 *
 * Both tests here drive getReport() through org.apache.catalina.startup.Tomcat, the same minimal
 * programmatic bootstrap org.bahmni.deployment.launch.Main (bundled inside
 * bahmni-embedded-tomcat-8.0.42.jar, downloaded in the Dockerfile) uses to start production.
 * tomcat-embed-core:8.0.42 was checked against that production jar by hashing the compiled
 * classes: Response, OutputBuffer, ErrorReportValve, StandardHost and Tomcat are byte-for-byte
 * identical between the two, so this runs the exact container code path production runs, not an
 * approximation of it.
 *
 * What was actually confirmed here (see PR #121's description for the full investigation): with
 * the fix in place (PR #108's `return`, plus this change's 403), a denied request on this real
 * container returns 403 with no report content in the body, as expected. Separately, driving the
 * pre-PR#108 controller (sendError with no return) through this same real container -- both as a
 * bare servlet and through the full Spring MVC stack with AuthenticationFilter wired in, with
 * report generation actually succeeding against a real JDBC connection -- still produced 403, not
 * 200. So the real container is not, by itself, the source of the 200 QA observed; whatever turns
 * this into 200 sits somewhere this repository does not control (most likely the reverse proxy in
 * front of bahmni-reports in a full Bahmni deployment, e.g. the bahmni-web image in
 * bahmni-docker -- tracked separately, see PR description). These tests therefore document and
 * lock in the correct denial behaviour at the container level; they do not reproduce the
 * QA-observed 200, because that could not be reproduced at this layer.
 */
public class MainReportControllerEmbeddedTomcatTest {

    private static final String REPORT_NAME = "someReport";
    private static final String REQUIRED_PRIVILEGE = "RequiredPrivilege";
    private static final String GENERIC_REPORTING_PRIVILEGE = "app:reports";
    private static final String SESSION_ID = "sessionId";
    /* applyHttpHeaders only sets a Content-Disposition/matching Content-Type for this format on
     * the success path; Tomcat's own error page never does, which is the leak signal below. */
    private static final String RESPONSE_TYPE = "text/csv";

    @Rule
    public TemporaryFolder tomcatBaseDir = new TemporaryFolder();

    private final MainReportControllerFixture fixture = new MainReportControllerFixture();
    private Tomcat tomcat;
    private int port;

    @Before
    public void stubReportConfig() {
        when(fixture.httpClient.get(any(URI.class))).thenReturn(reportsConfigJson());
        when(fixture.bahmniReportsProperties.getConfigFileUrl()).thenReturn("http://example.invalid/reports.json");
    }

    @After
    public void stopRealContainer() throws LifecycleException {
        if (tomcat == null) {
            return;
        }
        try {
            tomcat.stop();
        } finally {
            tomcat.destroy();
        }
    }

    /*
     * Thinnest possible bridge from a real servlet container to the real controller method: no
     * Spring dispatch, no interceptors, so the only thing that can make this test diverge from a
     * mock-based unit test is the container's own Response/OutputBuffer behaviour.
     */
    @Test
    public void shouldReturnForbiddenWithNoLeakedReportContentWhenUserLacksRequiredPrivilege() throws Exception {
        fixture.givenUserHasPrivileges(SESSION_ID, "SomeOtherPrivilege");
        MainReportController controller = fixture.buildController();

        startTomcat(context -> {
            Wrapper wrapper = Tomcat.addServlet(context, "report", new ReportServlet(controller));
            wrapper.addMapping("/report");
        });

        try (CloseableHttpResponse response = getReport()) {
            assertDeniedWithNoLeakedReportContent(response);
        }
    }

    /*
     * The bare-servlet test above proves the container's Response/OutputBuffer behaviour on its
     * own, but production never calls getReport() that way: every request passes through
     * DispatcherServlet and AuthenticationFilter first (SecurityConfig). This wires that same
     * pair -- not full SecurityConfig, which also pulls in Quartz and several real DataSources
     * via component-scanning the whole org.bahmni.reports package, none of which this needs --
     * so the "full Spring MVC stack" claim is enforced by CI rather than only asserted in the PR
     * description. The test user is given the generic "app:reports" privilege (so
     * AuthenticationFilter lets the request through) but not the report-specific
     * requiredPrivilege (denied inside getReport itself) -- the exact scenario BAH-5100
     * describes, as opposed to being denied earlier by the filter for an unrelated reason.
     */
    @Test
    public void shouldReturnForbiddenThroughFullSpringMvcStackWhenDeniedForSpecificReportPrivilege() throws Exception {
        fixture.givenUserHasPrivileges(SESSION_ID, GENERIC_REPORTING_PRIVILEGE);
        /*
         * callOpenMRS(), stubbed above, is what ReportAuthorization (inside getReport) checks
         * for the report-specific privilege. authenticate() is the separate, coarser check
         * AuthenticationFilter.preHandle makes before the request ever reaches the controller --
         * it has to let this request through (the user does have the generic privilege) for the
         * finer-grained denial inside getReport to be what's actually under test here.
         */
        when(fixture.openMRSAuthenticator.authenticate(SESSION_ID)).thenReturn(AuthenticationResponse.AUTHORIZED);

        TestWebConfig.fixture = fixture;
        startTomcat(context -> {
            AnnotationConfigWebApplicationContext applicationContext = new AnnotationConfigWebApplicationContext();
            applicationContext.register(TestWebConfig.class);
            DispatcherServlet dispatcherServlet = new DispatcherServlet(applicationContext);
            Tomcat.addServlet(context, "dispatcher", dispatcherServlet).addMapping("/*");
        });

        try (CloseableHttpResponse response = getReport()) {
            assertDeniedWithNoLeakedReportContent(response);
        }
    }

    private void assertDeniedWithNoLeakedReportContent(CloseableHttpResponse response) throws IOException {
        int statusCode = response.getStatusLine().getStatusCode();
        String body = response.getEntity() == null ? "" : EntityUtils.toString(response.getEntity());

        /*
         * The body is Tomcat's own ErrorReportValve HTML page (see
         * org.apache.catalina.valves.ErrorReportValve#report), not an empty response -- that
         * page is only reachable once sendError() has set status/message and the method has
         * returned without writing anything else.
         */
        assertEquals(403, statusCode);
        assertTrue("expected Tomcat's own error page naming the denial message, got: " + body,
                body.contains("Privileges is required to access report"));

        /*
         * Checking the body text alone only proves these two specific strings are absent, not
         * that no report content of any shape got through. applyHttpHeaders() sets a
         * Content-Disposition header (and a Content-Type matching RESPONSE_TYPE) only on the
         * success path; Tomcat's own error page sets neither, so their absence is a signal
         * that's independent of what the leaked content would actually look like.
         */
        assertNull("a Content-Disposition header means applyHttpHeaders() ran, i.e. report "
                        + "generation was reached despite the denial",
                response.getFirstHeader("Content-Disposition"));
        String contentTypeHeader = response.getFirstHeader("Content-Type") == null
                ? "" : response.getFirstHeader("Content-Type").getValue();
        assertTrue("expected Tomcat's default error Content-Type, not the " + RESPONSE_TYPE
                        + " a successful report response would carry; got: " + contentTypeHeader,
                !contentTypeHeader.contains(RESPONSE_TYPE));
        assertTrue("report content must not appear in a denied response, got: " + body,
                !body.contains(REPORT_NAME) && !body.toLowerCase().contains("patient"));
    }

    private CloseableHttpResponse getReport() throws IOException {
        CloseableHttpClient client = HttpClients.createDefault();
        HttpGet request = new HttpGet("http://localhost:" + port + "/report?name=" + REPORT_NAME
                + "&responseType=" + RESPONSE_TYPE);
        request.setHeader("Cookie", AuthenticationFilter.REPORTING_COOKIE_NAME + "=" + SESSION_ID);
        return client.execute(request);
    }

    private void startTomcat(ContextCustomizer customizer) throws Exception {
        /*
         * TemporaryFolder (recursively deleted by JUnit after the test) rather than
         * File.createTempDirectory(...).deleteOnExit(): deleteOnExit() only removes a directory
         * if it is empty at JVM shutdown, and Tomcat populates this one with work-directory
         * contents as soon as it starts, so it silently leaked a temp directory on every run.
         */
        File docBase = tomcatBaseDir.newFolder();

        tomcat = new Tomcat();
        tomcat.setPort(0);
        tomcat.setBaseDir(docBase.getAbsolutePath());

        Context context = tomcat.addContext("", docBase.getAbsolutePath());
        customizer.customize(context);

        tomcat.start();
        port = tomcat.getConnector().getLocalPort();
    }

    @FunctionalInterface
    private interface ContextCustomizer {
        void customize(Context context);
    }

    private static String reportsConfigJson() {
        return "{\"someReport\":{\"name\":\"" + REPORT_NAME + "\",\"type\":\"PatientReport\","
                + "\"requiredPrivilege\":\"" + REQUIRED_PRIVILEGE + "\"}}";
    }

    private static class ReportServlet extends HttpServlet {
        private final MainReportController controller;

        ReportServlet(MainReportController controller) {
            this.controller = controller;
        }

        @Override
        protected void doGet(HttpServletRequest req, HttpServletResponse resp)
                throws ServletException, IOException {
            ReportParams reportParams = new ReportParams();
            reportParams.setName(req.getParameter("name"));
            reportParams.setResponseType(req.getParameter("responseType"));
            controller.getReport(reportParams, resp, req);
        }
    }

    /*
     * Hand-wired, not @ComponentScan("org.bahmni.reports") like the real SecurityConfig: the
     * real config also pulls in Quartz/JPA/multiple real DataSources via PersistenceConfiguration
     * and QuartzConfiguration, none of which this test needs. Only the two things the scenario
     * actually depends on are wired here: AuthenticationFilter (the interceptor in front of
     * every endpoint) and MainReportController (the endpoint under test), both built from
     * `fixture`. That field is static and set by the test method just before this config class
     * is registered: DispatcherServlet defers refresh() until Tomcat initialises the servlet, so
     * there is no handle to this context's bean factory yet at the point the fixture needs to be
     * handed in -- a static field sidesteps that ordering instead of fighting it.
     */
    @Configuration
    @EnableWebMvc
    static class TestWebConfig extends WebMvcConfigurerAdapter {

        static MainReportControllerFixture fixture;

        @Bean
        public AuthenticationFilter authenticationFilter() {
            return new AuthenticationFilter(fixture.openMRSAuthenticator, fixture.bahmniReportsProperties);
        }

        @Bean
        public MainReportController mainReportController() {
            return fixture.buildController();
        }

        @Override
        public void addInterceptors(InterceptorRegistry registry) {
            registry.addInterceptor(authenticationFilter());
        }
    }
}
