/**
 * Copyright since 2026 Mifos Initiative
 *
 * <p>This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0. If a copy
 * of the MPL was not distributed with this file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */
package org.apache.fineract.infrastructure.report.integration;

import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import javax.sql.DataSource;
import org.apache.fineract.infrastructure.report.renderer.BirtRenderer;
import org.apache.fineract.infrastructure.report.service.BirtSqlDialectInterpolator;
import org.eclipse.birt.core.framework.Platform;
import org.eclipse.birt.report.engine.api.EngineConfig;
import org.eclipse.birt.report.engine.api.IReportEngine;
import org.eclipse.birt.report.engine.api.IReportEngineFactory;
import org.eclipse.birt.report.engine.api.IReportRunnable;
import org.eclipse.birt.report.engine.api.IRunTask;
import org.eclipse.birt.report.model.api.ReportDesignHandle;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Runs report designs through a real BIRT engine against a real PostgreSQL, without Apache
 * Fineract: the same steps {@code BirtReportingProcessServiceImpl} takes (interpolate the SQL, run
 * the design into a report document on a passed-in connection, render the document), minus the
 * Spring wiring around them.
 *
 * <p>Component integration tests use it to check what the engine actually produces, which the unit
 * tests cannot see and the Apache Fineract tests only see through HTTP.
 */
final class BirtEngineHarness {

    /** The test-only design in {@code src/test/resources/birt}: one JDBC data set over {@code test_item}. */
    static final Path ITEMS_DESIGN = Paths.get("src", "test", "resources", "birt", "Items_Test_Report.rptdesign");

    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:15-alpine")
            .withDatabaseName("birt_component")
            .withUsername("postgres")
            .withPassword("postgres");

    private static IReportEngine engine;

    private BirtEngineHarness() {}

    static synchronized IReportEngine engine() throws Exception {
        if (engine == null) {
            EngineConfig config = new EngineConfig();
            config.setLogConfig(null, Level.WARNING);
            Platform.startup(config);
            IReportEngineFactory factory = (IReportEngineFactory)
                    Platform.createFactoryObject(IReportEngineFactory.EXTENSION_REPORT_ENGINE_FACTORY);
            engine = factory.createReportEngine(config);
        }
        return engine;
    }

    static synchronized void startDatabase() {
        if (!POSTGRES.isRunning()) {
            POSTGRES.start();
        }
        awaitConnections();
    }

    /**
     * The container is reported started on its log line, but under load (the Apache Fineract
     * containers of the other integration tests run in the same build) the first connections can
     * still be dropped. Waiting for one to succeed keeps that from failing a test's setup.
     */
    private static void awaitConnections() {
        SQLException last = null;
        for (int attempt = 0; attempt < 30; attempt++) {
            try (Connection connection = connection()) {
                if (connection.isValid(5)) {
                    return;
                }
            } catch (SQLException e) {
                last = e;
            }
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        throw new IllegalStateException("PostgreSQL container does not accept connections", last);
    }

    static Connection connection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    static DataSource dataSource() {
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setUrl(POSTGRES.getJdbcUrl());
        dataSource.setUser(POSTGRES.getUsername());
        dataSource.setPassword(POSTGRES.getPassword());
        return dataSource;
    }

    static void sql(String... statements) throws SQLException {
        try (Connection connection = connection();
                Statement statement = connection.createStatement()) {
            for (String sql : statements) {
                statement.execute(sql);
            }
        }
    }

    static IReportRunnable open(Path design) throws Exception {
        return engine().openReportDesign(design.toAbsolutePath().toString());
    }

    /** Rewrites the design's SQL for PostgreSQL, as the plugin does before every run. */
    static void interpolate(IReportRunnable design) {
        new BirtSqlDialectInterpolator(dataSource()).interpolate((ReportDesignHandle) design.getDesignHandle());
    }

    /** The outcome of running a design: the report document, or the errors BIRT collected. */
    record Run(Path document, List<?> errors) {

        boolean failed() {
            return !errors.isEmpty();
        }
    }

    /**
     * Runs a design into a report document on {@code connection}, the way the plugin passes its
     * read-only connection in. BIRT reports SQL failures in the task's error list rather than by
     * throwing, so the errors are returned instead of being asserted here.
     */
    @SuppressWarnings("unchecked")
    static Run run(IReportRunnable design, Connection connection, Map<String, Object> parameters) throws Exception {
        Path document = Files.createTempFile("birt_component_", ".rptdocument");
        // Rendering reads it after this method returns, so it is removed when the test JVM exits.
        document.toFile().deleteOnExit();
        IRunTask task = engine().createRunTask(design);
        try {
            task.setErrorHandlingOption(IRunTask.CANCEL_ON_ERROR);
            task.getAppContext().put("OdaJDBCDriverPassInConnection", connection);
            task.getAppContext().put("OdaJDBCDriverPassInConnectionCloseAfterUse", false);
            task.setParameterValues(parameters);
            task.run(document.toString());
            return new Run(document, List.copyOf(task.getErrors()));
        } finally {
            task.close();
        }
    }

    /** The messages of BIRT's run errors and their causes, in one string for assertions. */
    static String messages(List<?> errors) {
        StringBuilder text = new StringBuilder();
        for (Object error : errors) {
            for (Throwable t = error instanceof Throwable throwable ? throwable : null; t != null; t = t.getCause()) {
                text.append(t.getMessage()).append('\n');
            }
            if (!(error instanceof Throwable)) {
                text.append(error).append('\n');
            }
        }
        return text.toString();
    }

    /** Renders a report document with one of the plugin's renderers and returns the bytes sent. */
    static byte[] render(BirtRenderer renderer, Path document, String reportName) throws Exception {
        Response response = renderer.render(engine(), document.toString(), reportName);
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        ((StreamingOutput) response.getEntity()).write(body);
        return body.toByteArray();
    }
}
