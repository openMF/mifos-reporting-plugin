/**
 * Copyright since 2026 Mifos Initiative
 *
 * <p>This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0. If a copy
 * of the MPL was not distributed with this file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */
package org.apache.fineract.infrastructure.report.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import org.apache.fineract.infrastructure.core.exception.PlatformApiDataValidationException;
import org.apache.fineract.infrastructure.core.exception.PlatformDataIntegrityException;
import org.eclipse.birt.report.engine.api.IGetParameterDefinitionTask;
import org.eclipse.birt.report.engine.api.IParameterDefn;
import org.eclipse.birt.report.engine.api.IReportEngine;
import org.eclipse.birt.report.engine.api.IReportRunnable;
import org.eclipse.birt.report.engine.api.IRunTask;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.support.StaticMessageSource;

/**
 * Validation of {@code R_*} report parameters against the parameter definitions of the design.
 *
 * <p>Test-plan cases: PRM-06, PRM-07, PRM-08, PRM-10. Tests for known defects are {@link Disabled}
 * with the defect id; remove the annotation when the defect is fixed.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("BIRT report parameter validation")
class BirtParameterValidationTest {

    @Mock
    private IReportEngine reportEngine;

    @Mock
    private IRunTask runTask;

    @Mock
    private IReportRunnable reportRunnable;

    @Mock
    private IGetParameterDefinitionTask paramTask;

    private BirtParameterMapper mapper;

    @BeforeEach
    void setUp() {
        // The real error handler, so the exception type and code are the ones the API would see.
        mapper = new BirtParameterMapper(new ReportErrorHandler(new StaticMessageSource()), reportEngine);
        lenient().when(runTask.getReportRunnable()).thenReturn(reportRunnable);
        lenient()
                .when(reportEngine.createGetParameterDefinitionTask(reportRunnable))
                .thenReturn(paramTask);
    }

    private void defineParameters(IParameterDefn... definitions) {
        when(paramTask.getParameterDefns(anyBoolean())).thenReturn(List.of(definitions));
    }

    private static IParameterDefn parameter(String name, int dataType, boolean required) {
        IParameterDefn definition = mock(IParameterDefn.class);
        lenient().when(definition.getName()).thenReturn(name);
        lenient().when(definition.getDataType()).thenReturn(dataType);
        lenient().when(definition.isRequired()).thenReturn(required);
        return definition;
    }

    @Test
    @DisplayName("PRM-08: a parameter the design does not declare is ignored")
    void unknownParameterIsIgnored() throws Exception {
        defineParameters(parameter("branch", IParameterDefn.TYPE_INTEGER, true));

        mapper.applyParameters(runTask, Map.of("branch", "1", "foo", "1"));

        verify(runTask).setParameterValue("branch", 1);
        verify(runTask, never()).setParameterValue(eq("foo"), any());
    }

    @ParameterizedTest(name = "R_fundId={0}")
    @ValueSource(strings = {"abc", "1 OR 1=1", "1;DROP TABLE m_office", "1.5"})
    @DisplayName("PRM-07 / PRM-10: a non-numeric value for an integer parameter is rejected before SQL runs")
    void nonNumericIntegerParameterIsRejected(String value) throws Exception {
        defineParameters(parameter("fundId", IParameterDefn.TYPE_INTEGER, false));

        PlatformDataIntegrityException ex = assertThrows(
                PlatformDataIntegrityException.class, () -> mapper.applyParameters(runTask, Map.of("fundId", value)));

        assertEquals("error.msg.reporting.invalid.parameter", ex.getGlobalisationMessageCode());
        assertTrue(ex.getDefaultUserMessage().contains("fundId"), ex.getDefaultUserMessage());
        verify(runTask, never()).setParameterValue(anyString(), any());
    }

    @ParameterizedTest(name = "startDate={0}")
    @ValueSource(strings = {"31/01/2026", "2026-02-30"})
    @DisplayName("A date in neither accepted format, or one that does not exist, is rejected and names the parameter")
    void wronglyFormattedDateIsRejected(String value) {
        defineParameters(parameter("startDate", IParameterDefn.TYPE_DATE, true));

        PlatformDataIntegrityException ex = assertThrows(
                PlatformDataIntegrityException.class,
                () -> mapper.applyParameters(runTask, Map.of("startDate", value)));

        assertEquals("error.msg.reporting.invalid.parameter", ex.getGlobalisationMessageCode());
        assertTrue(ex.getDefaultUserMessage().contains("startDate"), ex.getDefaultUserMessage());
    }

    @Test
    @DisplayName("Optional parameters without a value are left to the design default")
    void blankOptionalParameterIsNotSet() throws Exception {
        defineParameters(
                parameter("branch", IParameterDefn.TYPE_INTEGER, true),
                parameter("fundId", IParameterDefn.TYPE_INTEGER, false));

        mapper.applyParameters(runTask, Map.of("branch", "1"));

        verify(runTask).setParameterValue("branch", 1);
        verify(runTask, never()).setParameterValue(eq("fundId"), any());
    }

    @Test
    @Disabled("BUG-03: a missing required parameter raises PlatformDataIntegrityException, which Fineract maps to 403")
    @DisplayName("PRM-06: a missing required parameter is a validation error (HTTP 400)")
    void missingRequiredParameterIsValidationError() {
        defineParameters(parameter("branch", IParameterDefn.TYPE_INTEGER, true));

        PlatformApiDataValidationException ex =
                assertThrows(PlatformApiDataValidationException.class, () -> mapper.applyParameters(runTask, Map.of()));

        assertEquals("error.msg.reporting.missing.parameter", ex.getGlobalisationMessageCode());
    }

    @Test
    @Disabled("BUG-03: an invalid parameter value raises PlatformDataIntegrityException, which Fineract maps to 403")
    @DisplayName("PRM-07: an invalid parameter value is a validation error (HTTP 400)")
    void invalidParameterValueIsValidationError() {
        defineParameters(parameter("fundId", IParameterDefn.TYPE_INTEGER, false));

        PlatformApiDataValidationException ex = assertThrows(
                PlatformApiDataValidationException.class,
                () -> mapper.applyParameters(runTask, Map.of("fundId", "abc")));

        assertEquals("error.msg.reporting.invalid.parameter", ex.getGlobalisationMessageCode());
    }
}
