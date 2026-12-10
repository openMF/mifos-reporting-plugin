/**
 * Copyright since 2026 Mifos Initiative
 *
 * <p>This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0. If a copy
 * of the MPL was not distributed with this file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */
package org.apache.fineract.infrastructure.report.integration;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;

import io.restassured.http.ContentType;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Registering an uploaded BIRT design the way an administrator does: through Apache Fineract's
 * {@code POST /reports} (Admin → Manage Reports in the web app), not with SQL.
 *
 * <p>The other tests register reports with SQL into {@code stretchy_report}, which skips
 * Apache Fineract's validation of the report type and the {@code READ_<report>} permission it
 * creates. This class checks that path once. Test-plan case UPL-11.
 */
@DisplayName("BIRT report registration through the Apache Fineract API")
class BirtReportRegistrationIntegrationTest extends BirtIntegrationTestBase {

    private static final String REPORT = "Upl11_Registered_Report";
    /** Text of the first label in {@code Integration_Test_Report.rptdesign}, uploaded under {@link #REPORT}. */
    private static final String DESIGN_TEXT = "Integration Test Successful";

    private static int reportId;

    @BeforeAll
    static void uploadAndRegister() throws Exception {
        byte[] design = Files.readAllBytes(REPORTS_DIR.resolve("Integration_Test_Report.rptdesign"));
        given().spec(FineractApi.superUser())
                .multiPart("file", REPORT + ".rptdesign", design)
                .when()
                .post(FineractApi.API + "/birt/reports")
                .then()
                .statusCode(200);

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("reportName", REPORT);
        report.put("reportType", "BIRT");
        report.put("reportCategory", "Loan");
        report.put("reportSql", "");
        report.put("description", "Registered through the API by an integration test");
        report.put("useReport", true);
        reportId = given().spec(FineractApi.superUser())
                .contentType(ContentType.JSON)
                .body(report)
                .when()
                .post(FineractApi.API + "/reports")
                .then()
                .statusCode(200)
                .extract()
                .path("resourceId");
    }

    @Test
    @DisplayName("UPL-11: POST /reports stores the report with type BIRT and creates its READ permission")
    void registrationStoresTheReportAndItsPermission() {
        given().spec(FineractApi.superUser())
                .when()
                .get(FineractApi.API + "/reports/" + reportId)
                .then()
                .statusCode(200)
                .body("reportName", equalTo(REPORT))
                .body("reportType", equalTo("BIRT"));

        assertThat(FineractApi.sql("SELECT grouping || '|' || entity_name || '|' || action_name FROM m_permission"
                        + " WHERE code = 'READ_" + REPORT + "'"))
                .isEqualTo("report|" + REPORT + "|READ");
    }

    @Test
    @DisplayName("UPL-11: the report registered through the API renders the uploaded design")
    void registeredReportRendersTheUploadedDesign() throws Exception {
        byte[] pdf = FineractApi.runReport(REPORT, Map.of("output-type", "PDF"))
                .then()
                .statusCode(200)
                .contentType("application/pdf")
                .extract()
                .asByteArray();

        try (PDDocument document = Loader.loadPDF(pdf)) {
            assertThat(new PDFTextStripper().getText(document)).contains(DESIGN_TEXT);
        }
    }

    /**
     * The point of registering through the API: SQL registration writes the permission itself, so
     * only this path shows that the permission Apache Fineract creates is one a role can be given.
     */
    @Test
    @DisplayName("UPL-11: the READ permission Apache Fineract created lets a user run the report")
    void createdPermissionGrantsTheReport() {
        String reader = FineractApi.createUser("birt_upl11_reader", 1, List.of("READ_" + REPORT));

        FineractApi.runReport(DEFAULT_TENANT, reader, REPORT, Map.of("output-type", "PDF"))
                .then()
                .statusCode(200)
                .contentType("application/pdf");
    }
}
