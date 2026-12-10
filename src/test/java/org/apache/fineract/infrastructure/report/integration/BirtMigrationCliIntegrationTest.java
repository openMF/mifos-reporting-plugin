/**
 * Copyright since 2026 Mifos Initiative
 *
 * <p>This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0. If a copy
 * of the MPL was not distributed with this file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */
package org.apache.fineract.infrastructure.report.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.apache.fineract.infrastructure.report.migration.orchestrator.MigrationCli;
import org.apache.fineract.infrastructure.report.migration.orchestrator.MigrationOrchestrator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

/**
 * The Pentaho to BIRT converter run on the real {@code .prpt} files in {@code pentahoReports/}, and
 * the command line around it run as a separate process so its exit code is what a script would see.
 *
 * <p>Component level: no database, no Apache Fineract. Test-plan cases MIG-01, MIG-02 and
 * MIG-06. Tests for known defects are {@link Disabled} with the defect id; remove the annotation
 * when the defect is fixed.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("Pentaho to BIRT migration on the shipped reports")
class BirtMigrationCliIntegrationTest {

    private static final Path POSTGRES_REPORTS = Paths.get("pentahoReports", "Postgresql");
    private static final String FALLBACK_MARKER = "Fallback Scenario Active";

    /** Static, so it exists before {@link #convertTheShippedReports()} runs. */
    @TempDir
    static Path converted;

    private boolean batchSucceeded;

    @BeforeAll
    void convertTheShippedReports() {
        try (AnnotationConfigApplicationContext context =
                new AnnotationConfigApplicationContext("org.apache.fineract.infrastructure.report.migration")) {
            batchSucceeded = context.getBean(MigrationOrchestrator.class).migrate(POSTGRES_REPORTS, converted);
        }
    }

    private static List<Path> designs(Path directory) throws IOException {
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(p -> p.toString().endsWith(".rptdesign"))
                    .sorted()
                    .toList();
        }
    }

    private static long prptCount(Path directory) throws IOException {
        try (Stream<Path> files = Files.walk(directory)) {
            return files.filter(p -> p.toString().endsWith(".prpt")).count();
        }
    }

    /** Runs {@link MigrationCli} in its own JVM, with this test's classpath, and returns its exit code. */
    private static int runCli(String... args) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(Paths.get(System.getProperty("java.home"), "bin", "java").toString());
        command.add("-cp");
        command.add(System.getProperty("java.class.path"));
        command.add(MigrationCli.class.getName());
        command.addAll(List.of(args));
        // The output goes nowhere, so a chatty run cannot block on a full pipe, and the timeout
        // below still applies: reading the pipe to its end would wait for the process first.
        Process process = new ProcessBuilder(command)
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start();
        boolean finished = process.waitFor(5, TimeUnit.MINUTES);
        if (!finished) {
            process.destroyForcibly();
        }
        assertThat(finished).as("CLI finished within 5 minutes").isTrue();
        return process.exitValue();
    }

    @Test
    @DisplayName("MIG-01: every PostgreSQL report (Legacy and Microbank) is converted, one design per archive")
    void everyReportIsConverted() throws Exception {
        assertThat(batchSucceeded).isTrue();
        assertThat(designs(converted)).hasSize((int) prptCount(POSTGRES_REPORTS));
    }

    @Test
    @DisplayName("MIG-01: no converted design is the 'Fallback Scenario Active' placeholder")
    void noDesignIsAPlaceholder() throws Exception {
        List<String> placeholders = new ArrayList<>();
        for (Path design : designs(converted)) {
            if (Files.readString(design, StandardCharsets.UTF_8).contains(FALLBACK_MARKER)) {
                placeholders.add(design.getFileName().toString());
            }
        }
        assertThat(placeholders)
                .as("designs that are only a fallback placeholder")
                .isEmpty();
    }

    @Test
    @DisplayName("MIG-01: the BIRT engine opens every converted design")
    void everyDesignOpensInTheEngine() throws Exception {
        List<String> unreadable = new ArrayList<>();
        for (Path design : designs(converted)) {
            try {
                BirtEngineHarness.open(design);
            } catch (Exception e) {
                unreadable.add(design.getFileName() + ": " + e.getMessage());
            }
        }
        assertThat(unreadable).as("designs the engine rejects").isEmpty();
    }

    @Test
    @DisplayName("MIG-02: the CLI converts a single file given with -f and exits 0")
    void cliConvertsSingleFile(@TempDir Path target) throws Exception {
        Path balanceSheet = POSTGRES_REPORTS.resolve("Legacy").resolve("Balance Sheet.prpt");

        assertThat(runCli("-f", balanceSheet.toString(), "-t", target.toString()))
                .isZero();

        assertThat(designs(target))
                .extracting(p -> p.getFileName().toString())
                .containsExactly("Balance Sheet.rptdesign");
    }

    @Test
    @DisplayName("Outside the test plan: the CLI exits 1 on an unknown option and on a source that does not exist")
    void cliRejectsBadArguments(@TempDir Path target) throws Exception {
        assertThat(runCli("--bogus")).isEqualTo(1);
        assertThat(runCli("-s", target.resolve("missing").toString(), "-t", target.toString()))
                .isEqualTo(1);
    }

    @Test
    @Disabled("BUG-12: an archive that cannot be parsed is replaced by a placeholder and the CLI still exits 0")
    @DisplayName("MIG-06: the CLI exits non-zero when an archive in the batch cannot be converted")
    void cliFailsOnACorruptedArchive(@TempDir Path source, @TempDir Path target) throws Exception {
        Files.copy(
                POSTGRES_REPORTS.resolve("Legacy").resolve("Balance Sheet.prpt"), source.resolve("Balance Sheet.prpt"));
        Files.writeString(source.resolve("Broken.prpt"), "this is not a zip archive");

        assertThat(runCli("-s", source.toString(), "-t", target.toString())).isNotZero();
    }
}
