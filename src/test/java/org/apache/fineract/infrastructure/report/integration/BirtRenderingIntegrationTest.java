/**
 * Copyright since 2026 Mifos Initiative
 *
 * <p>This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0. If a copy
 * of the MPL was not distributed with this file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */
package org.apache.fineract.infrastructure.report.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import org.apache.fineract.infrastructure.report.config.BirtPluginProperties;
import org.apache.fineract.infrastructure.report.renderer.BirtRenderer;
import org.apache.fineract.infrastructure.report.renderer.CsvBirtRenderer;
import org.apache.fineract.infrastructure.report.renderer.HtmlBirtRenderer;
import org.apache.fineract.infrastructure.report.renderer.PdfBirtRenderer;
import org.apache.fineract.infrastructure.report.renderer.XlsExcelBirtRenderer;
import org.apache.fineract.infrastructure.report.renderer.XlsxExcelBirtRenderer;
import org.apache.fineract.infrastructure.report.renderer.XmlBirtRenderer;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.eclipse.birt.report.engine.api.IReportRunnable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.xml.sax.InputSource;

/**
 * Renders a design with a real data set through the real BIRT engine and reads the files back:
 * every format has to carry the rows the query returned, not just the right Content-Type.
 *
 * <p>Component level: PostgreSQL in a container, no Apache Fineract. Test-plan cases FMT-01 to
 * FMT-07, FMT-10 and FMT-11. Tests for known defects are {@link Disabled} with the defect id;
 * remove the annotation when the defect is fixed.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("BIRT rendering of real data in every format")
class BirtRenderingIntegrationTest {

    private static final String REPORT = "Items_Test_Report";
    /**
     * A Ukrainian item name, written as Unicode escapes so the source stays ASCII. It contains the
     * letters i (U+0456) and ye (U+0454), which only Ukrainian uses, so a font that lacks them shows.
     */
    private static final String CYRILLIC_NAME = "\u0411\u0435\u0442\u0430 \u041a\u043b\u0456\u0454\u043d\u0442";

    @BeforeAll
    void createData() throws Exception {
        BirtEngineHarness.startDatabase();
        BirtEngineHarness.sql(
                "DROP TABLE IF EXISTS test_item",
                "CREATE TABLE test_item (id integer PRIMARY KEY, name varchar(100), amount numeric(19, 6))",
                "INSERT INTO test_item VALUES (1, 'Alpha', 100.50), (2, '" + CYRILLIC_NAME
                        + "', 200), (3, 'Gamma', NULL)",
                // The same table, empty, in its own schema: a connection whose search_path points
                // there sees a report with no rows.
                "DROP SCHEMA IF EXISTS empty_report CASCADE",
                "CREATE SCHEMA empty_report",
                "CREATE TABLE empty_report.test_item (LIKE public.test_item)");
    }

    private byte[] render(BirtRenderer renderer, boolean empty) throws Exception {
        try (Connection connection = BirtEngineHarness.connection()) {
            if (empty) {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("SET search_path TO empty_report");
                }
            }
            IReportRunnable design = BirtEngineHarness.open(BirtEngineHarness.ITEMS_DESIGN);
            BirtEngineHarness.interpolate(design);
            BirtEngineHarness.Run run = BirtEngineHarness.run(design, connection, Map.of());
            assertThat(run.errors()).as("BIRT run errors").isEmpty();
            return BirtEngineHarness.render(renderer, run.document(), REPORT);
        }
    }

    private byte[] render(BirtRenderer renderer) throws Exception {
        return render(renderer, false);
    }

    private static String pdfText(byte[] pdf) throws Exception {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(document);
        }
    }

    private static List<String> spreadsheetCells(byte[] bytes) throws Exception {
        List<String> cells = new ArrayList<>();
        DataFormatter formatter = new DataFormatter();
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            for (Sheet sheet : workbook) {
                for (Row row : sheet) {
                    for (Cell cell : row) {
                        cells.add(formatter.formatCellValue(cell).trim());
                    }
                }
            }
        }
        return cells;
    }

    private static List<String> csvLines(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8)
                .lines()
                .map(String::strip)
                .filter(line -> !line.isEmpty())
                .toList();
    }

    @Test
    @DisplayName("FMT-01: the PDF opens and contains the header and every row")
    void pdfContainsRows() throws Exception {
        String text = pdfText(render(new PdfBirtRenderer(new BirtPluginProperties())));

        assertThat(text).contains("Item Name", "Alpha", "Gamma").containsPattern("100[.,]5");
    }

    @Test
    @Disabled("BUG-16: with the default fonts the Ukrainian letters i, yi, ye (U+0456, U+0457, U+0454) are dropped"
            + " from the PDF; the design uses the generic sans-serif font, which is not mapped to Noto Sans")
    @DisplayName("FMT-11: Cyrillic data is readable in the PDF with the default fonts")
    void pdfKeepsCyrillicText() throws Exception {
        String text = pdfText(render(new PdfBirtRenderer(new BirtPluginProperties())));

        assertThat(text).contains(CYRILLIC_NAME);
    }

    @Test
    @DisplayName("FMT-02: the HTML fragment contains a table with every row")
    void htmlContainsTable() throws Exception {
        String html = new String(render(new HtmlBirtRenderer()), StandardCharsets.UTF_8);

        assertThat(html).contains("<table", "Item Name", "Alpha", CYRILLIC_NAME, "Gamma");
    }

    @Test
    @DisplayName("FMT-04: the CSV is UTF-8 with one line per row after the header")
    void csvHasOneLinePerRow() throws Exception {
        List<String> lines = csvLines(render(new CsvBirtRenderer()));

        assertThat(lines).hasSize(4);
        assertThat(lines.get(0)).contains("Item Name");
        assertThat(String.join("\n", lines)).contains("Alpha", CYRILLIC_NAME, "Gamma");
    }

    /**
     * The spudsoft "xls" emitter writes an Excel 2003 XML spreadsheet (SpreadsheetML), not a binary
     * BIFF file. Excel opens it; POI cannot, so it is read as XML.
     */
    @Test
    @DisplayName("FMT-05: the XLS is an Excel XML spreadsheet that contains every row")
    void xlsContainsRows() throws Exception {
        String xls = new String(render(new XlsExcelBirtRenderer()), StandardCharsets.UTF_8);

        assertThat(xls).contains("urn:schemas-microsoft-com:office:spreadsheet");
        assertThat(xls).contains("Item Name", "Alpha", CYRILLIC_NAME, "Gamma");
    }

    @Test
    @DisplayName("FMT-06: the XLSX opens in POI and contains every row")
    void xlsxContainsRows() throws Exception {
        assertThat(spreadsheetCells(render(new XlsxExcelBirtRenderer())))
                .contains("Item Name", "Alpha", CYRILLIC_NAME, "Gamma");
    }

    @Test
    @Disabled("BUG-01: XML is advertised but the plugin ships no BIRT XML emitter, so rendering fails")
    @DisplayName("FMT-07: the XML is well-formed and contains every row")
    void xmlContainsRows() throws Exception {
        String xml = new String(render(new XmlBirtRenderer()), StandardCharsets.UTF_8);

        assertThatCode(() -> DocumentBuilderFactory.newInstance()
                        .newDocumentBuilder()
                        .parse(new InputSource(new StringReader(xml))))
                .doesNotThrowAnyException();
        assertThat(xml).contains("Alpha", "Gamma");
    }

    @Test
    @DisplayName("FMT-10: an empty report still renders as a PDF with the header")
    void emptyPdfHasHeader() throws Exception {
        String text = pdfText(render(new PdfBirtRenderer(new BirtPluginProperties()), true));

        assertThat(text).contains("Item Name").doesNotContain("Alpha");
    }

    /**
     * A table without a footer gives a header-only CSV. BUG-04 (a line of commas) comes from the
     * totals footer of Active_Loans_Details and is checked against Apache Fineract in {@code
     * BirtReportApiContractIntegrationTest}.
     */
    @Test
    @DisplayName("FMT-10: the CSV of an empty report is the header line only")
    void emptyCsvIsHeaderOnly() throws Exception {
        List<String> lines = csvLines(render(new CsvBirtRenderer(), true));

        assertThat(lines).hasSize(1);
        assertThat(lines.get(0)).contains("Item Name");
    }
}
