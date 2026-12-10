/**
 * Copyright since 2026 Mifos Initiative
 *
 * <p>This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0. If a copy
 * of the MPL was not distributed with this file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */
package org.apache.fineract.infrastructure.report.renderer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;
import java.io.ByteArrayOutputStream;
import java.util.stream.Stream;
import org.apache.fineract.infrastructure.report.config.BirtPluginProperties;
import org.eclipse.birt.report.engine.api.HTMLRenderOption;
import org.eclipse.birt.report.engine.api.IPDFRenderOption;
import org.eclipse.birt.report.engine.api.IRenderOption;
import org.eclipse.birt.report.engine.api.PDFRenderOption;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * What each renderer asks the BIRT engine for, and what it tells the HTTP client.
 *
 * <p>Test-plan cases: FMT-01 to FMT-07. Whether the engine can actually produce each format is
 * checked by {@code BirtRenderingIntegrationTest}.
 */
@DisplayName("BIRT renderer contract")
class BirtRendererContractTest {

    private static final StreamingOutput NO_OUTPUT = output -> {};

    static Stream<Arguments> renderers() {
        return Stream.of(
                Arguments.of(new PdfBirtRenderer(new BirtPluginProperties()), "pdf", "application/pdf", ".pdf"),
                Arguments.of(new HtmlBirtRenderer(), "html", "text/html", null),
                Arguments.of(new CsvBirtRenderer(), "csv", "text/csv", ".csv"),
                Arguments.of(new XlsExcelBirtRenderer(), "xls", "application/vnd.ms-excel", ".xls"),
                Arguments.of(
                        new XlsxExcelBirtRenderer(),
                        "xlsx",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                        ".xlsx"),
                Arguments.of(new XmlBirtRenderer(), "xml", "application/xml", ".xml"));
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("renderers")
    @DisplayName("FMT-01…FMT-07: Asks the engine for its format and writes to the response stream")
    void requestsItsFormat(AbstractBirtRenderer renderer, String format, String mediaType, String extension)
            throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        IRenderOption options = renderer.createRenderOption(output, "Active_Loans_Details");

        assertEquals(format, options.getOutputFormat());
        assertSame(output, options.getOutputStream());
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("renderers")
    @DisplayName("FMT-01…FMT-07: Sets the media type and, for downloads, a sanitised attachment file name")
    void setsMediaTypeAndFileName(AbstractBirtRenderer renderer, String format, String mediaType, String extension) {
        Response response = renderer.buildResponse(NO_OUTPUT, "Active Loans/Details");

        assertEquals(200, response.getStatus());
        assertEquals(mediaType, response.getMediaType().toString());
        Object disposition = response.getHeaderString("Content-Disposition");
        if (extension == null) {
            assertNull(disposition, "HTML is shown inline, not downloaded");
        } else {
            assertEquals("attachment; filename=\"Active_Loans_Details" + extension + "\"", disposition);
        }
    }

    @Test
    @DisplayName("FMT-02: HTML is rendered as an embeddable fragment")
    void htmlIsEmbeddable() throws Exception {
        HTMLRenderOption options =
                (HTMLRenderOption) new HtmlBirtRenderer().createRenderOption(new ByteArrayOutputStream(), "r");

        assertTrue(options.getEmbeddable());
    }

    @Test
    @DisplayName("FMT-01: PDF shrinks wide content to the page instead of cutting it off")
    void pdfFitsContentToPage() throws Exception {
        IRenderOption options =
                new PdfBirtRenderer(new BirtPluginProperties()).createRenderOption(new ByteArrayOutputStream(), "r");

        assertEquals(IPDFRenderOption.FIT_TO_PAGE_SIZE, options.getOption(IPDFRenderOption.PAGE_OVERFLOW));
    }

    @Test
    @DisplayName("FMT-11: PDF embeds fonts only when custom fonts are configured")
    void pdfEmbedsFontsOnlyWhenConfigured() throws Exception {
        PDFRenderOption defaults = (PDFRenderOption)
                new PdfBirtRenderer(new BirtPluginProperties()).createRenderOption(new ByteArrayOutputStream(), "r");
        assertFalse(defaults.isEmbededFont());

        BirtPluginProperties withFonts = new BirtPluginProperties();
        withFonts.setFontsPath("/opt/fonts");
        PDFRenderOption custom =
                (PDFRenderOption) new PdfBirtRenderer(withFonts).createRenderOption(new ByteArrayOutputStream(), "r");
        assertTrue(custom.isEmbededFont());
        assertEquals(Boolean.FALSE, custom.getOption(PDFRenderOption.PDF_FONT_SUBSTITUTION));
    }
}
