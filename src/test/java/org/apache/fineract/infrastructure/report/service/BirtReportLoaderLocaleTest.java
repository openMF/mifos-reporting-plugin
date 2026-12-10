/**
 * Copyright since 2026 Mifos Initiative
 *
 * <p>This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0. If a copy
 * of the MPL was not distributed with this file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */
package org.apache.fineract.infrastructure.report.service;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.exception.AbstractPlatformResourceNotFoundException;
import org.apache.fineract.infrastructure.core.service.ThreadLocalContextUtil;
import org.apache.fineract.infrastructure.report.config.BirtPluginProperties;
import org.eclipse.birt.report.engine.api.IReportEngine;
import org.eclipse.birt.report.engine.api.IReportRunnable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.cache.CacheManager;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Which design file a report name and a request locale resolve to.
 *
 * <p>Test-plan cases: LOC-01, LOC-02, PRM-12. Tests for known defects are {@link Disabled} with the
 * defect id; remove the annotation when the defect is fixed.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("BIRT report design lookup by locale")
class BirtReportLoaderLocaleTest {

    @Mock
    private IReportEngine reportEngine;

    @Mock
    private BirtPluginProperties birtProperties;

    @Mock
    private JdbcTemplate jdbcTemplate;

    @Mock
    private CacheManager cacheManager;

    @TempDir
    Path reportsDir;

    private BirtReportLoader loader;

    @BeforeEach
    void setUp() throws Exception {
        ThreadLocalContextUtil.setTenant(
                FineractPlatformTenant.builder().tenantIdentifier("default").build());
        when(birtProperties.getReportsPath()).thenReturn(reportsDir.toString());
        when(reportEngine.openReportDesign(anyString())).thenReturn(mock(IReportRunnable.class));
        loader = new BirtReportLoader(
                reportEngine,
                new BirtReportsDirectory(birtProperties, jdbcTemplate),
                new ReportErrorHandler(new StaticMessageSource()),
                cacheManager);
    }

    @AfterEach
    void tearDown() {
        ThreadLocalContextUtil.clearTenant();
    }

    private Path design(String fileName) throws Exception {
        return Files.writeString(reportsDir.resolve(fileName), "<report/>");
    }

    @Test
    @DisplayName("LOC-02: a design for the request language is preferred over the base design")
    void languageSpecificDesignIsPreferred() throws Exception {
        design("Sample.rptdesign");
        design("Sample_fr.rptdesign");

        assertNotNull(loader.loadReport("Sample", Locale.FRENCH));

        verify(reportEngine).openReportDesign(argThat((String path) -> path.endsWith("Sample_fr.rptdesign")));
    }

    @Test
    @DisplayName("English, or no locale, resolves to the base design")
    void englishResolvesToBaseDesign() throws Exception {
        design("Sample.rptdesign");

        loader.loadReport("Sample", Locale.ENGLISH);
        loader.loadReport("Sample", null);

        verify(reportEngine, times(2)).openReportDesign(argThat((String path) -> path.endsWith("Sample.rptdesign")));
    }

    @Test
    @Disabled(
            "BUG-02: with no Sample_fr.rptdesign the loader fails with 'Report file not found' instead of using Sample.rptdesign")
    @DisplayName("LOC-01: a language without its own design falls back to the base design")
    void missingLanguageFallsBackToBaseDesign() throws Exception {
        design("Sample.rptdesign");

        assertNotNull(loader.loadReport("Sample", Locale.FRENCH));

        verify(reportEngine).openReportDesign(argThat((String path) -> path.endsWith("Sample.rptdesign")));
    }

    @Test
    @Disabled(
            "BUG-03: a missing design raises PlatformDataIntegrityException, which Fineract maps to 403 instead of 404")
    @DisplayName("PRM-12: a report whose design file is missing is 'not found' (HTTP 404)")
    void missingDesignIsNotFound() {
        assertThrows(AbstractPlatformResourceNotFoundException.class, () -> loader.loadReport("Nope", null));
    }
}
