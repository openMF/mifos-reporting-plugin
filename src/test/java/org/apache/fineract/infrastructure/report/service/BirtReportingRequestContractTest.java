/**
 * Copyright since 2026 Mifos Initiative
 *
 * <p>This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0. If a copy
 * of the MPL was not distributed with this file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */
package org.apache.fineract.infrastructure.report.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.ws.rs.core.MultivaluedHashMap;
import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.core.Response;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import javax.sql.DataSource;
import org.apache.fineract.infrastructure.core.exception.PlatformApiDataValidationException;
import org.apache.fineract.infrastructure.report.config.BirtPluginProperties;
import org.apache.fineract.infrastructure.report.renderer.BirtRenderer;
import org.apache.fineract.infrastructure.report.util.DataSourceUtils;
import org.eclipse.birt.report.engine.api.IReportEngine;
import org.eclipse.birt.report.engine.api.IReportRunnable;
import org.eclipse.birt.report.engine.api.IRunTask;
import org.eclipse.birt.report.model.api.ReportDesignHandle;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

/**
 * Request-level contract of {@code /runreports} for BIRT reports: how the output type and the locale
 * are read from the query string, and which exception reaches Apache Fineract's exception mappers.
 *
 * <p>Test-plan cases: FMT-08, FMT-09, LOC-03. Tests for known defects are {@link Disabled} with the
 * defect id; remove the annotation when the defect is fixed.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("BIRT /runreports request contract")
class BirtReportingRequestContractTest {

    @Mock
    private IReportEngine reportEngine;

    @Mock
    private BirtReportExecutionFactory reportExecutionFactory;

    @Mock
    private BirtContextInjector contextInjector;

    @Mock
    private BirtParameterMapper parameterMapper;

    @Mock
    private BirtPluginProperties birtProperties;

    @Mock
    private DataSource dataSource;

    @Mock
    private PlatformTransactionManager transactionManager;

    @Mock
    private BirtSqlDialectInterpolator sqlDialectInterpolator;

    @Mock
    private ReportSecurityService reportSecurityService;

    @Mock
    private BirtReadOnlyConnectionFactory connectionFactory;

    @Mock
    private BirtRenderer pdfRenderer;

    @Mock
    private BirtRenderer htmlRenderer;

    @Mock
    private IRunTask runTask;

    @InjectMocks
    private BirtReportingProcessServiceImpl service;

    private MockedStatic<DataSourceUtils> dataSourceUtils;

    @BeforeEach
    void setUp() throws Exception {
        ReflectionTestUtils.setField(service, "birtRenderers", Map.of("PDF", pdfRenderer, "HTML", htmlRenderer));
        lenient().when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        Connection connection = mock(Connection.class);
        DatabaseMetaData metaData = mock(DatabaseMetaData.class);
        lenient().when(connection.getMetaData()).thenReturn(metaData);
        lenient().when(metaData.getURL()).thenReturn("jdbc:postgresql://localhost:5432/fineract_default");
        lenient().when(connectionFactory.open()).thenReturn(connection);

        IReportRunnable design = mock(IReportRunnable.class);
        lenient().when(design.getDesignHandle()).thenReturn(mock(ReportDesignHandle.class));
        lenient()
                .when(reportExecutionFactory.createExecutionRunnable(anyString(), any()))
                .thenReturn(design);
        lenient().when(reportEngine.createRunTask(design)).thenReturn(runTask);
        lenient().when(runTask.getAppContext()).thenReturn(new HashMap<>());
        lenient()
                .when(pdfRenderer.render(any(), anyString(), anyString()))
                .thenReturn(Response.ok().build());
        lenient()
                .when(htmlRenderer.render(any(), anyString(), anyString()))
                .thenReturn(Response.ok().build());

        dataSourceUtils = Mockito.mockStatic(DataSourceUtils.class);
        dataSourceUtils.when(() -> DataSourceUtils.getDriverClassName(any())).thenReturn("org.postgresql.Driver");
    }

    @AfterEach
    void tearDown() {
        dataSourceUtils.close();
    }

    private static MultivaluedMap<String, String> query(String... keyValues) {
        MultivaluedMap<String, String> params = new MultivaluedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            params.add(keyValues[i], keyValues[i + 1]);
        }
        return params;
    }

    @ParameterizedTest(name = "output-type={0}")
    @ValueSource(strings = {"pdf", "Pdf", "PDF"})
    @DisplayName("FMT-08: the output type is matched case-insensitively")
    void outputTypeIsCaseInsensitive(String outputType) throws Exception {
        service.processRequest("sample", query("output-type", outputType));

        verify(pdfRenderer).render(eq(reportEngine), anyString(), eq("sample"));
        verify(htmlRenderer, never()).render(any(), anyString(), anyString());
    }

    @Test
    @DisplayName("LOC-03: mifos.birt.default-locale overrides the locale sent with the request")
    void defaultLocaleOverridesRequestLocale() throws Exception {
        when(birtProperties.getDefaultLocale()).thenReturn("en");

        service.processRequest("sample", query("output-type", "PDF", "locale", "fr"));

        verify(runTask).setLocale(Locale.forLanguageTag("en"));
    }

    @Test
    @DisplayName("LOC-03: without a default locale the request locale is used")
    void requestLocaleIsUsedWithoutDefault() throws Exception {
        when(birtProperties.getDefaultLocale()).thenReturn("");

        service.processRequest("sample", query("output-type", "PDF", "locale", "fr"));

        verify(runTask).setLocale(Locale.forLanguageTag("fr"));
    }

    @Test
    @Disabled("BUG-03: an unsupported output type raises PlatformDataIntegrityException, which Fineract maps to 403")
    @DisplayName("FMT-09: an unsupported output type is a validation error (HTTP 400)")
    void unsupportedOutputTypeIsValidationError() {
        PlatformApiDataValidationException ex = assertThrows(
                PlatformApiDataValidationException.class,
                () -> service.processRequest("sample", query("output-type", "DOCX")));

        assertEquals("error.msg.invalid.outputType", ex.getGlobalisationMessageCode());
    }
}
