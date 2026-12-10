/**
 * Copyright since 2026 Mifos Initiative
 *
 * <p>This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0. If a copy
 * of the MPL was not distributed with this file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */
package org.apache.fineract.infrastructure.report.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.ws.rs.core.MultivaluedHashMap;
import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.Statement;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.apache.fineract.infrastructure.core.exception.PlatformDataIntegrityException;
import org.apache.fineract.infrastructure.dataqueries.data.ReportExportType;
import org.apache.fineract.infrastructure.report.config.BirtPluginProperties;
import org.apache.fineract.infrastructure.report.renderer.BirtRenderer;
import org.eclipse.birt.report.engine.api.IReportEngine;
import org.eclipse.birt.report.engine.api.IReportRunnable;
import org.eclipse.birt.report.engine.api.IRunTask;
import org.eclipse.birt.report.model.api.ReportDesignHandle;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.batch.core.scope.context.StepSynchronizationManager;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

@ExtendWith(MockitoExtension.class)
@DisplayName("BirtReportingProcessServiceImpl Tests")
class BirtReportingProcessServiceImplTest {

    @Mock
    private IReportEngine reportEngine;

    @Mock
    private BirtReportExecutionFactory reportExecutionFactory;

    @Mock
    private BirtContextInjector contextInjector;

    @Mock
    private BirtParameterMapper parameterMapper;

    @Mock
    private BirtRenderer pdfRenderer;

    @Mock
    private BirtRenderer htmlRenderer;

    @Mock
    private BirtRenderer xlsRenderer;

    @Mock
    private BirtRenderer xlsxRenderer;

    @Mock
    private BirtRenderer csvRenderer;

    @Mock
    private BirtPluginProperties birtProperties;

    @Mock
    private DataSource dataSource;

    @Mock
    private PlatformTransactionManager transactionManager;

    @Mock
    private BirtSqlDialectInterpolator sqlDialectInterpolator;

    @Mock
    private BirtRenderer xmlRenderer;

    @Mock
    private ReportSecurityService reportSecurityService;

    @Mock
    private BirtReadOnlyConnectionFactory connectionFactory;

    @Mock
    private KycReportDataService kycReportDataService;

    @InjectMocks
    private BirtReportingProcessServiceImpl service;

    private MockedStatic<org.apache.fineract.infrastructure.report.util.DataSourceUtils> mockedReportDataSourceUtils;

    private Connection mockConnection;

    @BeforeEach
    void setUp() throws Exception {
        Map<String, BirtRenderer> renderers = Map.of(
                "PDF", pdfRenderer,
                "HTML", htmlRenderer,
                "XLS", xlsRenderer,
                "XLSX", xlsxRenderer,
                "CSV", csvRenderer,
                "XML", xmlRenderer);
        ReflectionTestUtils.setField(service, "birtRenderers", renderers);

        lenient().when(birtProperties.getDefaultLocale()).thenReturn("en");
        lenient().when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        mockConnection = mock(Connection.class);
        DatabaseMetaData metaData = mock(DatabaseMetaData.class);
        lenient().when(mockConnection.getMetaData()).thenReturn(metaData);
        lenient().when(metaData.getURL()).thenReturn("jdbc:postgresql://localhost:5432/fineract_tenant");
        lenient().when(mockConnection.createStatement()).thenReturn(mock(Statement.class));
        lenient().when(connectionFactory.open()).thenReturn(mockConnection);

        mockedReportDataSourceUtils = mockStatic(org.apache.fineract.infrastructure.report.util.DataSourceUtils.class);
        mockedReportDataSourceUtils
                .when(() -> org.apache.fineract.infrastructure.report.util.DataSourceUtils.getDriverClassName(any()))
                .thenReturn("org.postgresql.Driver");
    }

    @AfterEach
    void tearDown() {
        if (mockedReportDataSourceUtils != null) {
            mockedReportDataSourceUtils.close();
        }
    }

    private MultivaluedMap<String, String> queryParams(String outputType) {
        MultivaluedMap<String, String> params = new MultivaluedHashMap<>();
        if (outputType != null) {
            params.add("output-type", outputType);
        }
        return params;
    }

    @Test
    @DisplayName("Should extract only R_ prefixed parameters")
    void shouldExtractOnlyParamsWithR_Prefix() {
        MultivaluedMap<String, String> params = new MultivaluedHashMap<>();
        params.add("R_startDate", "15 May 2026");
        params.add("R_officeId", "1");
        params.add("R_clientId", "42");
        params.add("output-type", "PDF");
        params.add("ignoreThis", "value");

        Map<String, String> result = service.getReportParams("sample", params);

        assertNotNull(result);
        assertEquals(3, result.size());
        assertEquals("15 May 2026", result.get("startDate"));
        assertEquals("1", result.get("officeId"));
        assertEquals("42", result.get("clientId"));
    }

    @Test
    @DisplayName("FMT-09: Should throw exception for invalid output type")
    void shouldThrowWhenOutputTypeIsInvalid() {
        PlatformDataIntegrityException ex = assertThrows(
                PlatformDataIntegrityException.class, () -> service.processRequest("sample", queryParams("INVALID")));

        assertEquals("error.msg.invalid.outputType", ex.getGlobalisationMessageCode());
    }

    @ParameterizedTest
    @CsvSource({
        "PDF, application/pdf",
        "HTML, text/html",
        "XLS, application/vnd.ms-excel",
        "XLSX, application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "CSV, text/csv",
        "XML, application/xml"
    })
    @DisplayName("FMT-01…FMT-06: Should support all major export formats via streaming")
    void shouldSupportAllExportFormats(String outputType, String expectedMimeType) throws Exception {
        IReportRunnable design = mock(IReportRunnable.class);
        ReportDesignHandle designHandle = mock(ReportDesignHandle.class);
        IRunTask task = mock(IRunTask.class);
        HashMap<String, Object> appContext = new HashMap<>();

        when(task.getAppContext()).thenReturn(appContext);
        when(reportExecutionFactory.createExecutionRunnable(anyString(), any())).thenReturn(design);
        when(design.getDesignHandle()).thenReturn(designHandle);
        when(reportEngine.createRunTask(design)).thenReturn(task);

        BirtRenderer renderer = getRendererForType(outputType);
        when(renderer.render(eq(reportEngine), anyString(), anyString()))
                .thenReturn(Response.ok().type(expectedMimeType).build());

        doNothing().when(parameterMapper).applyParameters(any(), any());

        Response response = service.processRequest("sample", queryParams(outputType));

        assertNotNull(response);
        assertEquals(200, response.getStatus());
        assertEquals(expectedMimeType, response.getMediaType().toString());
    }

    @Test
    @DisplayName("Should return correct list of supported export targets")
    void shouldReturnSupportedExportTargets() {
        List<ReportExportType> targets = service.getAvailableExportTargets();

        assertNotNull(targets);
        assertEquals(6, targets.size());
        assertTrue(targets.stream().anyMatch(t -> "PDF".equals(t.getKey())));
        assertTrue(targets.stream().anyMatch(t -> "XLS".equals(t.getKey())));
        assertTrue(targets.stream().anyMatch(t -> "XLSX".equals(t.getKey())));
        assertTrue(targets.stream().anyMatch(t -> "CSV".equals(t.getKey())));
        assertTrue(targets.stream().anyMatch(t -> "HTML".equals(t.getKey())));
        assertTrue(targets.stream().anyMatch(t -> "XML".equals(t.getKey())));
    }

    @Test
    @DisplayName("PRM-12: Should preserve specific exception when report file is not found")
    void shouldThrowWhenReportFileNotFound() {
        when(reportExecutionFactory.createExecutionRunnable(anyString(), any()))
                .thenThrow(
                        new PlatformDataIntegrityException("error.msg.reporting.report.not.found", "Report not found"));

        PlatformDataIntegrityException ex = assertThrows(
                PlatformDataIntegrityException.class, () -> service.processRequest("missing", queryParams("PDF")));

        // After the fix we must NOT re-wrap PlatformDataIntegrityException
        assertEquals("error.msg.reporting.report.not.found", ex.getGlobalisationMessageCode());
        assertTrue(ex.getDefaultUserMessage().contains("Report not found"));
    }

    @Test
    @DisplayName("PRM-06: Should propagate missing required parameter exception without re-wrapping")
    void shouldPropagateMissingParameterException() throws Exception {
        IReportRunnable design = mock(IReportRunnable.class);
        ReportDesignHandle designHandle = mock(ReportDesignHandle.class);
        IRunTask task = mock(IRunTask.class);
        HashMap<String, Object> appContext = new HashMap<>();

        when(task.getAppContext()).thenReturn(appContext);
        when(reportExecutionFactory.createExecutionRunnable(anyString(), any())).thenReturn(design);
        when(design.getDesignHandle()).thenReturn(designHandle);
        when(reportEngine.createRunTask(design)).thenReturn(task);

        // Simulate the improved BirtParameterMapper throwing a specific missing-parameter exception
        doThrow(new PlatformDataIntegrityException(
                        "error.msg.reporting.missing.parameter", "Required parameter(s) not provided: branch"))
                .when(parameterMapper)
                .applyParameters(any(), any());

        PlatformDataIntegrityException ex = assertThrows(
                PlatformDataIntegrityException.class,
                () -> service.processRequest("Active_Loans_Details", queryParams("PDF")));

        // Critical: the specific code and message must reach the client
        assertEquals("error.msg.reporting.missing.parameter", ex.getGlobalisationMessageCode());
        assertTrue(ex.getDefaultUserMessage().contains("branch"));
    }

    @Test
    @DisplayName("Should call all collaborators and inject tenant context correctly")
    void shouldCallCollaboratorsInCorrectOrder() throws Exception {
        IReportRunnable design = mock(IReportRunnable.class);
        ReportDesignHandle designHandle = mock(ReportDesignHandle.class);
        IRunTask task = mock(IRunTask.class);
        HashMap<String, Object> appContext = new HashMap<>();

        when(task.getAppContext()).thenReturn(appContext);
        when(reportExecutionFactory.createExecutionRunnable(anyString(), any())).thenReturn(design);
        when(design.getDesignHandle()).thenReturn(designHandle);
        when(reportEngine.createRunTask(design)).thenReturn(task);
        when(pdfRenderer.render(eq(reportEngine), anyString(), anyString()))
                .thenReturn(Response.ok().build());

        service.processRequest("sample", queryParams("PDF"));

        // Verify the setConnectionDetail logic successfully populated the appContext
        assertEquals("org.postgresql.Driver", appContext.get("OdaJDBCDriverClass"));
        assertEquals("jdbc:postgresql://localhost:5432/fineract_tenant", appContext.get("OdaJDBCDriverUrl"));

        /*
         * No credentials: BIRT takes the pass-in connection and returns before
         * reading a user or password, so publishing them would only expose the
         * tenant's decrypted database password to report scripts.
         */
        assertNull(appContext.get("OdaJDBCDriverUser"));
        assertNull(appContext.get("OdaJDBCDriverPassword"));

        org.mockito.InOrder inOrder = org.mockito.Mockito.inOrder(
                reportExecutionFactory, sqlDialectInterpolator, parameterMapper, contextInjector, task, pdfRenderer);

        inOrder.verify(reportExecutionFactory).createExecutionRunnable(eq("sample"), any());
        inOrder.verify(sqlDialectInterpolator).interpolate(designHandle);
        inOrder.verify(parameterMapper).applyParameters(eq(task), any());
        inOrder.verify(contextInjector).injectContextParameters(task);
        inOrder.verify(task).run(anyString());
        inOrder.verify(pdfRenderer).render(eq(reportEngine), anyString(), eq("sample"));
    }

    @Test
    @DisplayName("Should close BIRT run task after database execution completes")
    void shouldCloseTaskAfterRendering() throws Exception {
        IReportRunnable design = mock(IReportRunnable.class);
        ReportDesignHandle designHandle = mock(ReportDesignHandle.class);
        IRunTask task = mock(IRunTask.class);
        HashMap<String, Object> appContext = new HashMap<>();

        when(task.getAppContext()).thenReturn(appContext);
        when(reportExecutionFactory.createExecutionRunnable(anyString(), any())).thenReturn(design);
        when(design.getDesignHandle()).thenReturn(designHandle);
        when(reportEngine.createRunTask(design)).thenReturn(task);
        when(pdfRenderer.render(eq(reportEngine), anyString(), anyString()))
                .thenReturn(Response.ok().build());

        service.processRequest("sample", queryParams("PDF"));

        verify(task).close();
    }

    @Test
    @DisplayName("FMT-03: Should default to HTML when output type is missing")
    void shouldDefaultToHtmlWhenOutputTypeIsMissing() throws Exception {
        IReportRunnable design = mock(IReportRunnable.class);
        ReportDesignHandle designHandle = mock(ReportDesignHandle.class);
        IRunTask task = mock(IRunTask.class);
        HashMap<String, Object> appContext = new HashMap<>();

        when(task.getAppContext()).thenReturn(appContext);
        when(reportExecutionFactory.createExecutionRunnable(anyString(), any())).thenReturn(design);
        when(design.getDesignHandle()).thenReturn(designHandle);
        when(reportEngine.createRunTask(design)).thenReturn(task);
        when(htmlRenderer.render(eq(reportEngine), anyString(), anyString()))
                .thenReturn(Response.ok().type("text/html").build());

        MultivaluedMap<String, String> params = new MultivaluedHashMap<>();
        Response response = service.processRequest("sample", params);

        assertEquals(200, response.getStatus());
        verify(htmlRenderer).render(eq(reportEngine), anyString(), eq("sample"));
    }

    @Test
    @DisplayName("Should ignore blank report parameters")
    void shouldIgnoreBlankReportParameters() {
        MultivaluedMap<String, String> params = new MultivaluedHashMap<>();
        params.add("R_clientId", "");
        params.add("R_officeId", "1");

        Map<String, String> result = service.getReportParams("sample", params);

        assertEquals(1, result.size());
        assertEquals("1", result.get("officeId"));
    }

    @Test
    @DisplayName("Should close run task when rendering stream setup throws exception")
    void shouldCloseTaskWhenRendererThrowsException() throws Exception {
        IReportRunnable design = mock(IReportRunnable.class);
        ReportDesignHandle designHandle = mock(ReportDesignHandle.class);
        IRunTask task = mock(IRunTask.class);
        HashMap<String, Object> appContext = new HashMap<>();

        when(task.getAppContext()).thenReturn(appContext);
        when(reportExecutionFactory.createExecutionRunnable(anyString(), any())).thenReturn(design);
        when(design.getDesignHandle()).thenReturn(designHandle);
        when(reportEngine.createRunTask(design)).thenReturn(task);
        when(pdfRenderer.render(eq(reportEngine), anyString(), anyString()))
                .thenThrow(new RuntimeException("Renderer stream setup failure"));

        assertThrows(PlatformDataIntegrityException.class, () -> service.processRequest("sample", queryParams("PDF")));

        verify(task).close();
    }

    /**
     * Dropped rather than rejected. The value never reached the report anyway — the parameter mapper
     * skips these names and the context injector overwrites them — so failing the request would turn
     * a no-op into an outage for stored report mailing jobs that still carry {@code R_userhierarchy}.
     */
    @Test
    @DisplayName("PRM-09: Should drop client-supplied server-managed parameters, whatever their casing")
    void shouldDropClientSuppliedServerManagedParameters() {
        MultivaluedMap<String, String> params = new MultivaluedHashMap<>();
        params.add("R_userid", "1");
        params.add("R_userHierarchy", ".");
        params.add("R_officeId", "1");

        Map<String, String> result = service.getReportParams("sample", params);

        assertEquals(Map.of("officeId", "1"), result);
    }

    @Test
    @DisplayName("SEC-04: Should verify the report grant before anything is loaded or executed")
    void shouldCheckPermissionBeforeExecuting() {
        doThrow(new PlatformDataIntegrityException("error.denied", "denied"))
                .when(reportSecurityService)
                .checkReportExecutionPermission("sample");

        assertThrows(PlatformDataIntegrityException.class, () -> service.processRequest("sample", queryParams("PDF")));

        verify(reportExecutionFactory, never()).createExecutionRunnable(anyString(), any());
    }

    /**
     * The connection itself is {@code BirtReadOnlyConnectionFactory}'s business, and is covered
     * there. What belongs here is that the service asks it for one, gives BIRT only the guarded
     * view, and hands the connection back however the run ends.
     */
    @Test
    @DisplayName("Should run the report on a connection from the factory and always hand it back")
    void shouldRunOnAFactoryConnectionAndReleaseIt() throws Exception {
        IReportRunnable design = mock(IReportRunnable.class);
        ReportDesignHandle designHandle = mock(ReportDesignHandle.class);
        IRunTask task = mock(IRunTask.class);
        HashMap<String, Object> appContext = new HashMap<>();
        Connection guarded = mock(Connection.class);

        when(task.getAppContext()).thenReturn(appContext);
        when(connectionFactory.guard(mockConnection)).thenReturn(guarded);
        when(reportExecutionFactory.createExecutionRunnable(anyString(), any())).thenReturn(design);
        when(design.getDesignHandle()).thenReturn(designHandle);
        when(reportEngine.createRunTask(design)).thenReturn(task);
        when(pdfRenderer.render(eq(reportEngine), anyString(), anyString()))
                .thenReturn(Response.ok().type("application/pdf").build());

        service.processRequest("sample", queryParams("PDF"));

        InOrder inOrder = inOrder(connectionFactory, task);
        inOrder.verify(connectionFactory).open();
        inOrder.verify(task).run(anyString());
        inOrder.verify(connectionFactory).release(mockConnection);

        assertSame(guarded, appContext.get("OdaJDBCDriverPassInConnection"));
        assertEquals(false, appContext.get("OdaJDBCDriverPassInConnectionCloseAfterUse"));
    }

    @Test
    @DisplayName("Should hand the connection back when the report run fails")
    void shouldReleaseTheConnectionWhenTheRunFails() throws Exception {
        IReportRunnable design = mock(IReportRunnable.class);
        ReportDesignHandle designHandle = mock(ReportDesignHandle.class);
        IRunTask task = mock(IRunTask.class);

        when(task.getAppContext()).thenReturn(new HashMap<>());
        when(reportExecutionFactory.createExecutionRunnable(anyString(), any())).thenReturn(design);
        when(design.getDesignHandle()).thenReturn(designHandle);
        when(reportEngine.createRunTask(design)).thenReturn(task);
        doThrow(new RuntimeException("boom")).when(task).run(anyString());

        assertThrows(PlatformDataIntegrityException.class, () -> service.processRequest("sample", queryParams("PDF")));

        verify(connectionFactory).release(mockConnection);
    }

    @Test
    @DisplayName("PRM-09: Should apply the server-derived user context after the client parameters")
    void shouldInjectServerContextAfterClientParameters() throws Exception {
        IReportRunnable design = mock(IReportRunnable.class);
        ReportDesignHandle designHandle = mock(ReportDesignHandle.class);
        IRunTask task = mock(IRunTask.class);
        HashMap<String, Object> appContext = new HashMap<>();

        when(task.getAppContext()).thenReturn(appContext);
        when(reportExecutionFactory.createExecutionRunnable(anyString(), any())).thenReturn(design);
        when(design.getDesignHandle()).thenReturn(designHandle);
        when(reportEngine.createRunTask(design)).thenReturn(task);
        when(pdfRenderer.render(eq(reportEngine), anyString(), anyString()))
                .thenReturn(Response.ok().type("application/pdf").build());

        service.processRequest("sample", queryParams("PDF"));

        InOrder inOrder = inOrder(parameterMapper, contextInjector, task);
        inOrder.verify(parameterMapper).applyParameters(eq(task), any());
        inOrder.verify(contextInjector).injectContextParameters(task);
        inOrder.verify(task).run(anyString());
    }

    @Test
    @DisplayName("Should hand a report mailing job the rendered report as a ByteArrayOutputStream")
    void shouldBufferReportInsideBatchStep() throws Exception {
        StreamingOutput stream = output -> output.write("report".getBytes(StandardCharsets.UTF_8));
        stubReportRun(stream);
        when(birtProperties.getBufferedReportMaxSizeBytes()).thenReturn(6L);

        StepSynchronizationManager.register(mock(StepExecution.class));
        try {
            Response response = service.processRequest("sample", queryParams("PDF"));

            assertEquals(ByteArrayOutputStream.class, response.getEntity().getClass());
            assertEquals("report", response.getEntity().toString());
            assertEquals("application/pdf", response.getMediaType().toString());
        } finally {
            StepSynchronizationManager.release();
        }
    }

    @Test
    @DisplayName("Should keep streaming the report outside a batch step")
    void shouldStreamReportOutsideBatchStep() throws Exception {
        StreamingOutput stream = mock(StreamingOutput.class);
        stubReportRun(stream);

        Response response = service.processRequest("sample", queryParams("PDF"));

        assertSame(stream, response.getEntity());
        verify(stream, never()).write(any());
    }

    @Test
    @DisplayName("Should fail the report mailing job when rendering the report fails")
    void shouldFailWhenBufferingFailsInsideBatchStep() throws Exception {
        StreamingOutput stream = output -> {
            throw new IOException("render failed");
        };
        stubReportRun(stream);
        when(birtProperties.getBufferedReportMaxSizeBytes()).thenReturn(1024L);

        StepSynchronizationManager.register(mock(StepExecution.class));
        try {
            assertThrows(
                    PlatformDataIntegrityException.class, () -> service.processRequest("sample", queryParams("PDF")));
        } finally {
            StepSynchronizationManager.release();
        }
    }

    @Test
    @DisplayName("Should fail instead of handing over a report cut short at the size limit")
    void shouldFailWhenReportExceedsBufferLimit() throws Exception {
        StreamingOutput stream = output -> {
            output.write("report".getBytes(StandardCharsets.UTF_8));
            output.write('!');
        };
        stubReportRun(stream);
        when(birtProperties.getBufferedReportMaxSizeBytes()).thenReturn(6L);

        StepSynchronizationManager.register(mock(StepExecution.class));
        try {
            PlatformDataIntegrityException ex = assertThrows(
                    PlatformDataIntegrityException.class, () -> service.processRequest("sample", queryParams("PDF")));

            assertEquals("error.msg.reporting.output.too.large", ex.getGlobalisationMessageCode());
        } finally {
            StepSynchronizationManager.release();
        }
    }

    private void stubReportRun(StreamingOutput stream) throws Exception {
        IReportRunnable design = mock(IReportRunnable.class);
        IRunTask task = mock(IRunTask.class);

        when(task.getAppContext()).thenReturn(new HashMap<>());
        when(reportExecutionFactory.createExecutionRunnable(anyString(), any())).thenReturn(design);
        when(design.getDesignHandle()).thenReturn(mock(ReportDesignHandle.class));
        when(reportEngine.createRunTask(design)).thenReturn(task);
        when(pdfRenderer.render(eq(reportEngine), anyString(), anyString()))
                .thenReturn(Response.ok(stream).type("application/pdf").build());
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"KYCNaturalPerson", "KYCLegalPerson"})
    void kycUsesExistingBirtPipelineWithPrivateExecutionDataAndSecureHeaders(String report) throws Exception {
        IReportRunnable design = mock(IReportRunnable.class);
        ReportDesignHandle handle = mock(ReportDesignHandle.class);
        IRunTask task = mock(IRunTask.class);
        HashMap<String, Object> appContext = new HashMap<>();
        var rows = List.of(Map.of("section", "Client", "label", "Name", "value", "Scoped client"));
        when(kycReportDataService.snapshot(report, 7L)).thenReturn(rows);
        when(task.getAppContext()).thenReturn(appContext);
        when(reportExecutionFactory.createExecutionRunnable(eq(report), any())).thenReturn(design);
        when(design.getDesignHandle()).thenReturn(handle);
        when(reportEngine.createRunTask(design)).thenReturn(task);
        when(pdfRenderer.render(eq(reportEngine), anyString(), eq(report)))
                .thenReturn(Response.ok().type("application/pdf").build());
        var params = new MultivaluedHashMap<String, String>();
        params.add("R_clientId", "7");
        // The KYC path defaults to PDF even though general BIRT reports default to HTML.
        try (var response = service.processRequest(report, params)) {
            assertEquals("application/pdf", response.getMediaType().toString());
            assertEquals("no-store, private", response.getHeaderString("Cache-Control"));
            assertEquals("nosniff", response.getHeaderString("X-Content-Type-Options"));
        }
        assertSame(rows, appContext.get(KycReportDataService.APP_CONTEXT_KEY));
        verify(parameterMapper).applyParameters(task, Map.of("clientId", "7"));
        InOrder order = inOrder(reportSecurityService, kycReportDataService, reportExecutionFactory, task);
        order.verify(reportSecurityService).checkReportExecutionPermission(report);
        order.verify(kycReportDataService).snapshot(report, 7L);
        order.verify(reportExecutionFactory).createExecutionRunnable(eq(report), any());
        order.verify(task).run(anyString());
    }

    @Test
    void kycAccessFailureIsPreservedAndNeverStartsBirt() {
        when(kycReportDataService.snapshot("KYCNaturalPerson", 7L))
                .thenThrow(new org.apache.fineract.portfolio.client.exception.ClientNotFoundException(7L));
        var params = new MultivaluedHashMap<String, String>();
        params.add("R_clientId", "7");
        assertThrows(
                org.apache.fineract.portfolio.client.exception.ClientNotFoundException.class,
                () -> service.processRequest("KYCNaturalPerson", params));
        org.mockito.Mockito.verifyNoInteractions(reportExecutionFactory, reportEngine, connectionFactory);
    }

    @Test
    void invalidKycRequestNeverReadsClientOrStartsBirt() {
        var params = new MultivaluedHashMap<String, String>();
        params.add("R_clientId", "0");
        assertThrows(jakarta.ws.rs.BadRequestException.class, () -> service.processRequest("KYCNaturalPerson", params));
        params.putSingle("R_clientId", "7");
        params.add("output-type", "HTML");
        assertThrows(jakarta.ws.rs.BadRequestException.class, () -> service.processRequest("KYCNaturalPerson", params));
        org.mockito.Mockito.verifyNoInteractions(
                kycReportDataService, reportExecutionFactory, reportEngine, connectionFactory);
    }

    private BirtRenderer getRendererForType(String outputType) {
        return switch (outputType.toUpperCase()) {
            case "PDF" -> pdfRenderer;
            case "HTML" -> htmlRenderer;
            case "CSV" -> csvRenderer;
            case "XLS" -> xlsRenderer;
            case "XLSX" -> xlsxRenderer;
            case "XML" -> xmlRenderer;
            default -> htmlRenderer;
        };
    }
}
