/**
 * Copyright since 2026 Mifos Initiative
 *
 * <p>This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0. If a copy
 * of the MPL was not distributed with this file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */
package org.apache.fineract.infrastructure.report.integration;

import static org.assertj.core.api.Assertions.assertThat;

import io.restassured.response.Response;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The HTTP contract of {@code /runreports} for BIRT reports against a real Apache Fineract with the
 * plugin installed, on a tenant without business data.
 *
 * <p>Test-plan cases FMT-01, FMT-03, FMT-07, FMT-08, FMT-09, FMT-10, PRM-06, PRM-07, PRM-09,
 * PRM-10, PRM-11, PRM-12, SEC-01 and LOC-01. Tests for known defects are {@link Disabled} with the
 * defect id; remove the annotation when the defect is fixed.
 */
@DisplayName("BIRT /runreports HTTP contract")
class BirtReportApiContractIntegrationTest extends BirtIntegrationTestBase {

    private static final String STATIC_REPORT = "Integration_Test_Report";
    private static final String LOANS_REPORT = "Active_Loans_Details";
    /** Registered in stretchy_report, but no design file exists for it. */
    private static final String REPORT_WITHOUT_DESIGN = "Birt_IT_Missing_Design";

    private static final Map<String, String> ALL_LOANS = Map.of(
            "R_branch", "1",
            "R_loanOfficer", "-1",
            "R_currencyId", "-1",
            "R_loanProductId", "-1",
            "R_fundId", "-1",
            "R_loanPurposeId", "-1");

    @BeforeAll
    static void registerReports() {
        FineractApi.registerBirtReport(STATIC_REPORT);
        FineractApi.registerBirtReport(REPORT_WITHOUT_DESIGN);
    }

    private static Map<String, String> allLoansWith(String key, String value) {
        Map<String, String> params = new java.util.HashMap<>(ALL_LOANS);
        params.put(key, value);
        return params;
    }

    private static long officeCount() {
        return Long.parseLong(FineractApi.sql("SELECT count(*) FROM m_office"));
    }

    @Test
    @DisplayName("SEC-01: a request without credentials is refused with 401")
    void unauthenticatedRequestIsRefused() {
        FineractApi.runReport(DEFAULT_TENANT, null, STATIC_REPORT, Map.of("output-type", "PDF"))
                .then()
                .statusCode(401);
    }

    @Test
    @DisplayName("SEC-01: a wrong password is refused with 401")
    void wrongPasswordIsRefused() {
        FineractApi.runReport(
                        DEFAULT_TENANT,
                        FineractApi.basicAuth("mifos", "wrong"),
                        STATIC_REPORT,
                        Map.of("output-type", "PDF"))
                .then()
                .statusCode(401);
    }

    @Test
    @DisplayName("PRM-11: an unknown report is 404")
    void unknownReportIsNotFound() {
        FineractApi.runReport("Birt_IT_No_Such_Report", Map.of("output-type", "PDF"))
                .then()
                .statusCode(404);
    }

    @Test
    @DisplayName("FMT-01: the PDF is a real PDF with the report's text")
    void pdfIsValid() throws Exception {
        Response response = FineractApi.runReport(STATIC_REPORT, Map.of("output-type", "PDF"));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.header("Content-Disposition"))
                .contains("attachment")
                .contains(".pdf");
        try (PDDocument pdf = Loader.loadPDF(response.asByteArray())) {
            assertThat(new PDFTextStripper().getText(pdf)).contains("Integration Test Successful");
        }
    }

    @ParameterizedTest(name = "output-type={0}")
    @ValueSource(strings = {"pdf", "Pdf"})
    @DisplayName("FMT-08: the output type is case-insensitive")
    void outputTypeIsCaseInsensitive(String outputType) {
        FineractApi.runReport(STATIC_REPORT, Map.of("output-type", outputType))
                .then()
                .statusCode(200)
                .contentType("application/pdf");
    }

    @Test
    @DisplayName("FMT-03: without output-type the report is HTML")
    void defaultOutputTypeIsHtml() {
        Response response = FineractApi.runReport(STATIC_REPORT, Map.of());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.contentType()).startsWith("text/html");
        assertThat(response.asString()).contains("Integration Test Successful");
    }

    @Test
    @DisplayName("PRM-09: userhierarchy and userid sent by the client are ignored, not rejected")
    void clientSuppliedUserContextIsIgnored() {
        Map<String, String> params = allLoansWith("R_userhierarchy", ".");
        params.put("R_userid", "999");
        params.put("output-type", "CSV");

        FineractApi.runReport(LOANS_REPORT, params).then().statusCode(200);
    }

    @ParameterizedTest(name = "R_branch={0}")
    @ValueSource(strings = {"1 OR 1=1", "1;DROP TABLE m_office", "1) OR (1=1"})
    @DisplayName("PRM-10: SQL in a parameter is never executed")
    void sqlInParameterIsNotExecuted(String branch) {
        long offices = officeCount();

        Response response = FineractApi.runReport(LOANS_REPORT, allLoansWith("R_branch", branch));

        // The request has to be answered, not fail on the server; BUG-18 is that it answers 200.
        assertThat(response.statusCode()).as(response.asString()).isLessThan(500);

        assertThat(FineractApi.sql("SELECT to_regclass('m_office') IS NOT NULL"))
                .isEqualTo("t");
        assertThat(officeCount()).isEqualTo(offices);
    }

    @ParameterizedTest(name = "R_branch={0}")
    @ValueSource(strings = {"1 OR 1=1", "1;DROP TABLE m_office"})
    @Disabled("BUG-18: a numeric parameter with trailing garbage is accepted (HTTP 200) instead of being rejected")
    @DisplayName("PRM-10: a numeric parameter that is not a number is rejected with 400")
    void nonNumericParameterIsRejected(String branch) {
        Response response = FineractApi.runReport(LOANS_REPORT, allLoansWith("R_branch", branch));

        assertThat(response.statusCode()).isEqualTo(400);
    }

    @Test
    @DisplayName("PRM-12: the error for a report without a design file does not reveal server paths")
    void missingDesignErrorHidesPaths() {
        Response response = FineractApi.runReport(REPORT_WITHOUT_DESIGN, Map.of("output-type", "PDF"));

        assertThat(response.statusCode()).isNotEqualTo(200);
        assertThat(response.asString()).doesNotContain("/app/birt").doesNotContain(".rptdesign");
    }

    @Test
    @Disabled("BUG-01: XML is advertised but the plugin ships no BIRT XML emitter, so the request fails with 500")
    @DisplayName("FMT-07: output-type=XML returns well-formed XML")
    void xmlIsReturned() {
        Response response = FineractApi.runReport(STATIC_REPORT, Map.of("output-type", "XML"));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.contentType()).startsWith("application/xml");
        assertThat(response.asString()).contains("Integration Test Successful");
    }

    @Test
    @Disabled(
            "BUG-02: with locale=fr and no Integration_Test_Report_fr.rptdesign the plugin answers 'Report file not found'")
    @DisplayName("LOC-01: a locale without its own design falls back to the base design")
    void localeFallsBackToBaseDesign() {
        FineractApi.runReport(STATIC_REPORT, Map.of("output-type", "PDF", "locale", "fr"))
                .then()
                .statusCode(200)
                .contentType("application/pdf");
    }

    @Test
    @Disabled("BUG-03: an unsupported output type is answered with 403 'data integrity issue' instead of 400")
    @DisplayName("FMT-09: an unsupported output type is 400 with error.msg.invalid.outputType")
    void unsupportedOutputTypeIsBadRequest() {
        Response response = FineractApi.runReport(STATIC_REPORT, Map.of("output-type", "DOCX"));

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.asString()).contains("error.msg.invalid.outputType");
    }

    @Test
    @Disabled("BUG-03: a missing required parameter is answered with 403 'data integrity issue' instead of 400")
    @DisplayName("PRM-06: a missing required parameter is 400 and names the parameter")
    void missingRequiredParameterIsBadRequest() {
        Response response = FineractApi.runReport(LOANS_REPORT, Map.of("output-type", "CSV"));

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.asString())
                .contains("error.msg.reporting.missing.parameter")
                .contains("branch");
    }

    @Test
    @Disabled("BUG-03: an invalid parameter value is answered with 403 'data integrity issue' instead of 400")
    @DisplayName("PRM-07: a non-numeric value for a numeric parameter is 400")
    void invalidParameterIsBadRequest() {
        Response response = FineractApi.runReport(LOANS_REPORT, allLoansWith("R_fundId", "abc"));

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.asString()).contains("error.msg.reporting.invalid.parameter");
    }

    @Test
    @Disabled("BUG-03: a registered report without a design file is answered with 403 instead of 404")
    @DisplayName("PRM-12: a registered report whose design file is missing is 404")
    void missingDesignIsNotFound() {
        FineractApi.runReport(REPORT_WITHOUT_DESIGN, Map.of("output-type", "PDF"))
                .then()
                .statusCode(404);
    }

    @Test
    @Disabled("BUG-04: the CSV of an empty Active_Loans_Details contains a line of commas after the header")
    @DisplayName("FMT-10: the CSV of an empty report is the header line only")
    void emptyCsvIsHeaderOnly() {
        Map<String, String> params = allLoansWith("R_branch", "1");
        params.put("output-type", "CSV");
        // A fund id that does not exist: the report is empty whatever data other tests created.
        params.put("R_fundId", "987654");
        Response response = FineractApi.runReport(LOANS_REPORT, params);

        assertThat(response.statusCode()).isEqualTo(200);
        List<String> lines = new String(response.asByteArray(), StandardCharsets.UTF_8)
                .lines()
                .filter(line -> !line.isBlank())
                .toList();
        assertThat(lines).hasSize(1);
    }
}
