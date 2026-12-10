/**
 * Copyright since 2026 Mifos Initiative
 *
 * <p>This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0. If a copy
 * of the MPL was not distributed with this file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */
package org.apache.fineract.infrastructure.report.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.Map;
import org.apache.fineract.infrastructure.report.renderer.CsvBirtRenderer;
import org.eclipse.birt.report.engine.api.IReportRunnable;
import org.eclipse.birt.report.model.api.OdaDataSetHandle;
import org.eclipse.birt.report.model.api.ReportDesignHandle;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * A design written for MySQL (backticks, {@code IFNULL}, single-quoted aliases) runs on PostgreSQL
 * only because {@code BirtSqlDialectInterpolator} rewrites it first.
 *
 * <p>Component level: PostgreSQL in a container, no Apache Fineract. Test-plan case DB-03.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("MySQL-syntax report SQL on PostgreSQL")
class BirtSqlDialectPostgresIntegrationTest {

    @BeforeAll
    void createData() throws Exception {
        BirtEngineHarness.startDatabase();
        BirtEngineHarness.sql(
                "CREATE TABLE IF NOT EXISTS dialect_item (id integer PRIMARY KEY, name varchar(100), amount numeric)",
                "TRUNCATE dialect_item",
                "INSERT INTO dialect_item VALUES (1, 'Alpha', NULL)");
    }

    private static IReportRunnable designOver(String table) throws Exception {
        IReportRunnable design = BirtEngineHarness.open(BirtEngineHarness.ITEMS_DESIGN);
        OdaDataSetHandle dataSet =
                (OdaDataSetHandle) ((ReportDesignHandle) design.getDesignHandle()).findDataSet("ItemDS");
        dataSet.setQueryText(dataSet.getQueryText().replace("test_item", table));
        return design;
    }

    @Test
    @DisplayName("DB-03: Without the rewrite PostgreSQL rejects the MySQL syntax")
    void mysqlSyntaxFailsWithoutRewrite() throws Exception {
        IReportRunnable design = designOver("dialect_item");

        try (Connection connection = BirtEngineHarness.connection()) {
            BirtEngineHarness.Run run = BirtEngineHarness.run(design, connection, Map.of());
            assertThat(run.failed())
                    .as("the unrewritten query should fail on PostgreSQL")
                    .isTrue();
            // Fails on the MySQL syntax itself, not on a missing table or a broken design.
            assertThat(BirtEngineHarness.messages(run.errors())).containsIgnoringCase("syntax error");
        }
    }

    @Test
    @DisplayName("DB-03: after the rewrite the query runs and IFNULL becomes coalesce")
    void rewrittenSqlRuns() throws Exception {
        IReportRunnable design = designOver("dialect_item");
        BirtEngineHarness.interpolate(design);

        try (Connection connection = BirtEngineHarness.connection()) {
            BirtEngineHarness.Run run = BirtEngineHarness.run(design, connection, Map.of());
            assertThat(run.errors()).isEmpty();

            String csv = new String(
                    BirtEngineHarness.render(new CsvBirtRenderer(), run.document(), "dialect"), StandardCharsets.UTF_8);
            // amount is NULL in the table: coalesce turns it into 0 in the row for Alpha.
            assertThat(csv.lines().filter(line -> line.contains("Alpha")))
                    .singleElement()
                    .satisfies(line -> assertThat(line).containsPattern(",\\s*\"?0(\\.0+)?\"?\\s*$"));
        }
    }
}
