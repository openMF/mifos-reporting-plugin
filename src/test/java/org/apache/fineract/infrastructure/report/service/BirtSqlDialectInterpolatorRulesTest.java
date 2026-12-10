/**
 * Copyright since 2026 Mifos Initiative
 *
 * <p>This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0. If a copy
 * of the MPL was not distributed with this file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */
package org.apache.fineract.infrastructure.report.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.util.List;
import javax.sql.DataSource;
import org.eclipse.birt.report.model.api.OdaDataSetHandle;
import org.eclipse.birt.report.model.api.ReportDesignHandle;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * One test per PostgreSQL rewrite rule of {@link BirtSqlDialectInterpolator}, so a regression in a
 * single rule names the rule.
 *
 * <p>Test-plan case: DB-03. Whether the rewritten SQL is accepted by a real PostgreSQL is checked by
 * {@code BirtSqlDialectPostgresIntegrationTest}.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("BirtSqlDialectInterpolator PostgreSQL rules")
class BirtSqlDialectInterpolatorRulesTest {

    @Mock
    private DataSource dataSource;

    @Mock
    private Connection connection;

    @Mock
    private DatabaseMetaData metaData;

    @Mock
    private ReportDesignHandle designHandle;

    @Mock
    private OdaDataSetHandle dataSet;

    @InjectMocks
    private BirtSqlDialectInterpolator interpolator;

    @BeforeEach
    void setUp() throws Exception {
        lenient().when(dataSource.getConnection()).thenReturn(connection);
        lenient().when(connection.getMetaData()).thenReturn(metaData);
        lenient().when(metaData.getDatabaseProductName()).thenReturn("PostgreSQL");
        lenient().when(designHandle.getAllDataSets()).thenReturn(List.of(dataSet));
    }

    private String rewrite(String sql) throws Exception {
        when(dataSet.getQueryText()).thenReturn(sql);
        interpolator.interpolate(designHandle);
        ArgumentCaptor<String> rewritten = ArgumentCaptor.forClass(String.class);
        verify(dataSet).setQueryText(rewritten.capture());
        return rewritten.getValue();
    }

    @Test
    @DisplayName("DB-03: Single-quoted column aliases become double-quoted identifiers")
    void singleQuotedAlias() throws Exception {
        assertEquals(
                "SELECT c.display_name AS \"Client Name\" FROM m_client c",
                rewrite("SELECT c.display_name AS 'Client Name' FROM m_client c"));
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
            delimiter = '|',
            value = {
                "WHERE o.id = ?|WHERE o.id = CAST(? AS bigint)",
                "WHERE office_id >= ?|WHERE office_id >= CAST(? AS bigint)",
                "WHERE l.product_id <> ?|WHERE l.product_id <> CAST(? AS bigint)"
            })
    @DisplayName("DB-03: A positional parameter compared with an id column is cast to bigint")
    void idParameterIsCast(String where, String expected) throws Exception {
        assertEquals("SELECT 1 FROM m_loan l " + expected, rewrite("SELECT 1 FROM m_loan l " + where));
    }

    @Test
    @DisplayName("DB-03: DATE_ADD(?, INTERVAL n DAY) becomes interval arithmetic")
    void dateAdd() throws Exception {
        assertEquals(
                "SELECT 1 FROM m_loan WHERE expected_maturedon_date < (? + INTERVAL '30 day')",
                rewrite("SELECT 1 FROM m_loan WHERE expected_maturedon_date < DATE_ADD(?, INTERVAL 30 DAY)"));
    }

    @Test
    @DisplayName("DB-03: A MySQL variable initialised in a derived table is replaced by a constant")
    void variableInitialisation() throws Exception {
        assertEquals(
                "SELECT t.* FROM m_loan t, (SELECT 0.0) AS init_var",
                rewrite("SELECT t.* FROM m_loan t, (SELECT @rn := 0) AS r"));
    }

    @Test
    @DisplayName("DB-03: A MySQL running-balance variable is replaced by a constant column")
    void runningBalanceVariable() throws Exception {
        assertEquals(
                "SELECT amount, 0.0 AS running_balance FROM m_savings_account_transaction",
                rewrite("SELECT amount, @bal := @bal + amount AS balance FROM m_savings_account_transaction"));
    }

    @Test
    @DisplayName("DB-03: ifnull, FUNC_NULL and backticks are rewritten in one pass")
    void nullFunctionsAndBackticks() throws Exception {
        assertEquals(
                "SELECT coalesce(a, 0), coalesce(b, 0) FROM m_loan",
                rewrite("SELECT IFNULL(a, 0), FUNC_NULL(b, 0) FROM `m_loan`"));
    }

    @Test
    @DisplayName("DB-03: SQL that needs no rewrite is left untouched")
    void portableSqlIsNotTouched() throws Exception {
        when(dataSet.getQueryText()).thenReturn("SELECT o.name FROM m_office o WHERE o.hierarchy LIKE ?");

        interpolator.interpolate(designHandle);

        verify(dataSet, never()).setQueryText(anyString());
    }
}
