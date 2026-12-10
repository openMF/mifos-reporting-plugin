/**
 * Copyright since 2026 Mifos Initiative
 *
 * <p>This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0. If a copy
 * of the MPL was not distributed with this file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */
package org.apache.fineract.infrastructure.report.migration.orchestrator;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.fineract.infrastructure.report.migration.builder.BirtDomBuilder;
import org.apache.fineract.infrastructure.report.migration.exporter.BirtXmlExporter;
import org.apache.fineract.infrastructure.report.migration.parser.PentahoArchiveMemoryLoader;
import org.apache.fineract.infrastructure.report.migration.parser.PentahoPrptParser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;

/**
 * How a batch migration reports files it cannot convert, and where it writes the results.
 *
 * <p>Test-plan cases: MIG-01, MIG-06, MIG-08. Tests for known defects are {@link Disabled} with
 * the defect id; remove the annotation when the defect is fixed.
 */
@DisplayName("MigrationOrchestrator failures and output naming")
class MigrationOrchestratorFailureTest {

    private static final String FALLBACK_MARKER = "Fallback Scenario Active";

    @TempDir
    Path source;

    @TempDir
    Path target;

    private MigrationOrchestrator orchestrator;

    @BeforeEach
    void setUp() {
        PentahoArchiveMemoryLoader memoryLoader = new PentahoArchiveMemoryLoader();
        @SuppressWarnings("unchecked")
        ObjectProvider<BirtDomBuilder> domBuilders = Mockito.mock(ObjectProvider.class);
        Mockito.when(domBuilders.getObject()).thenAnswer(invocation -> new BirtDomBuilder());
        orchestrator = new MigrationOrchestrator(
                memoryLoader, new PentahoPrptParser(memoryLoader), new BirtXmlExporter(), domBuilders);
    }

    private static Path validPrpt(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            zip.putNextEntry(new ZipEntry("datasources/sql-ds.xml"));
            zip.write("<data><query name=\"q1\"><static-query>SELECT 1</static-query></query></data>"
                    .getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("datadefinition.xml"));
            zip.write("<data/>".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("layout.xml"));
            zip.write("<layout/>".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return file;
    }

    private static Path corruptPrpt(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        return Files.writeString(file, "this is not a zip archive");
    }

    private List<Path> outputs() throws IOException {
        try (Stream<Path> files = Files.list(target)) {
            return files.sorted().toList();
        }
    }

    @Test
    @DisplayName("MIG-06: a corrupted archive does not stop the rest of the batch")
    void corruptedArchiveDoesNotStopTheBatch() throws Exception {
        validPrpt(source.resolve("Good.prpt"));
        corruptPrpt(source.resolve("Broken.prpt"));

        orchestrator.migrate(source, target);

        String good = Files.readString(target.resolve("Good.rptdesign"));
        assertThat(good).contains("<report").doesNotContain(FALLBACK_MARKER);
    }

    @Test
    @DisplayName("MIG-01: MariaDB folders are skipped, PostgreSQL ones are converted")
    void mariaDbFoldersAreSkipped() throws Exception {
        validPrpt(source.resolve("MariaDB").resolve("Legacy").resolve("Skipped.prpt"));
        validPrpt(source.resolve("Postgresql").resolve("Legacy").resolve("Converted.prpt"));

        assertThat(orchestrator.migrate(source, target)).isTrue();

        assertThat(outputs()).extracting(p -> p.getFileName().toString()).containsExactly("Converted.rptdesign");
    }

    @Test
    @Disabled(
            "BUG-12: an archive that cannot be parsed gets a 'Fallback Scenario Active' stub and is counted as a success")
    @DisplayName("MIG-06: a batch with an archive that cannot be parsed reports failure")
    void unparseableArchiveFailsTheBatch() throws Exception {
        validPrpt(source.resolve("Good.prpt"));
        corruptPrpt(source.resolve("Broken.prpt"));

        assertThat(orchestrator.migrate(source, target)).isFalse();
    }

    @Test
    @Disabled("BUG-12: a 'Fallback Scenario Active' stub is written in place of the report that failed to convert")
    @DisplayName("MIG-06: no placeholder design is written for an archive that failed to convert")
    void noPlaceholderForFailedArchive() throws Exception {
        corruptPrpt(source.resolve("Broken.prpt"));

        orchestrator.migrate(source, target);

        assertThat(target.resolve("Broken.rptdesign")).doesNotExist();
    }

    @Test
    @Disabled(
            "BUG-13: the output keeps the .prpt file name, spaces and '(Pentaho)' included, so it never matches a report name")
    @DisplayName("MIG-08: the output file name is a usable report name")
    void outputFileNameIsAReportName() throws Exception {
        validPrpt(source.resolve("Active Loans - Details(Pentaho).prpt"));

        orchestrator.migrate(source, target);

        assertThat(outputs())
                .singleElement()
                .satisfies(p -> assertThat(p.getFileName().toString()).matches("[A-Za-z0-9_]+\\.rptdesign"));
    }
}
