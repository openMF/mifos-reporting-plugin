/**
 * Copyright since 2026 Mifos Initiative
 *
 * <p>This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0. If a copy
 * of the MPL was not distributed with this file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */
package org.apache.fineract.infrastructure.report.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.UUID;
import javax.sql.DataSource;
import liquibase.integration.spring.SpringLiquibase;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

/** Runs the migration that holds the test-only report with the contexts the plugin passes to Liquibase at startup. */
@DisplayName("Reporting migration contexts")
class ReportingMigrationContextIntegrationTest {

    private static final String CHANGELOG =
            "classpath:/db/changelog/tenant/module/reporting/parts/001-enable-active-loans-report.xml";

    private static PostgreSQLContainer<?> postgres;

    @BeforeAll
    static void start() {
        postgres = new PostgreSQLContainer<>("postgres:15-alpine");
        postgres.start();
    }

    @AfterAll
    static void stop() {
        postgres.stop();
    }

    @Test
    @DisplayName("A normal start leaves out the test-only report")
    void normalStartLeavesOutTheTestReport() throws Exception {
        final JdbcTemplate jdbc = migrate(BirtPluginLiquibaseConfiguration.liquibaseContexts(null));

        assertEquals(0, count(jdbc, "Integration_Test_Report"));
        assertEquals(1, count(jdbc, "Active_Loans_Details"));
        assertEquals(
                0,
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM m_permission WHERE code = 'READ_Integration_Test_Report'",
                        Integer.class));
    }

    @Test
    @DisplayName("The test context registers the test-only report")
    void testContextRegistersTheTestReport() throws Exception {
        final JdbcTemplate jdbc = migrate(BirtPluginLiquibaseConfiguration.liquibaseContexts("test"));

        assertEquals(1, count(jdbc, "Integration_Test_Report"));
        assertEquals(1, count(jdbc, "Active_Loans_Details"));
    }

    private static int count(final JdbcTemplate jdbc, final String reportName) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM stretchy_report WHERE report_name = ?", Integer.class, reportName);
    }

    /** A fresh schema with the Fineract tables the migrations write to, migrated with {@code contexts}. */
    private static JdbcTemplate migrate(final String contexts) throws Exception {
        final String schema = "mx731_" + UUID.randomUUID().toString().replace("-", "");
        new JdbcTemplate(new DriverManagerDataSource(
                        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()))
                .execute("CREATE SCHEMA " + schema);
        final DataSource dataSource = new DriverManagerDataSource(
                postgres.getJdbcUrl() + "&currentSchema=" + schema, postgres.getUsername(), postgres.getPassword());
        final JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        // Relevant columns from the Fineract schema
        jdbc.execute("CREATE TABLE stretchy_report(id serial PRIMARY KEY, report_name varchar(100) NOT NULL UNIQUE,"
                + " report_type varchar(20) NOT NULL, report_subtype varchar(20), report_category varchar(45),"
                + " report_sql text, description text, core_report boolean DEFAULT false,"
                + " use_report boolean DEFAULT false, self_service_user_report boolean NOT NULL DEFAULT false)");
        jdbc.execute(
                "CREATE TABLE stretchy_parameter(id serial PRIMARY KEY, parameter_name varchar(45) NOT NULL UNIQUE)");
        jdbc.execute("CREATE TABLE stretchy_report_parameter(id serial PRIMARY KEY, report_id int NOT NULL,"
                + " parameter_id int NOT NULL, report_parameter_name varchar(45))");
        jdbc.execute("CREATE TABLE m_permission(id serial PRIMARY KEY, grouping varchar(45),"
                + " code varchar(100) NOT NULL UNIQUE, entity_name varchar(100), action_name varchar(100),"
                + " can_maker_checker boolean NOT NULL)");
        jdbc.execute("CREATE TABLE m_role_permission(role_id bigint, permission_id int)");

        final SpringLiquibase liquibase = new SpringLiquibase();
        liquibase.setDataSource(dataSource);
        liquibase.setChangeLog(CHANGELOG);
        liquibase.setContexts(contexts);
        liquibase.afterPropertiesSet();
        return jdbc;
    }
}
