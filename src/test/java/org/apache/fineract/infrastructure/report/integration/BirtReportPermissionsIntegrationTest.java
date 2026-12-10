/**
 * Copyright since 2026 Mifos Initiative
 *
 * <p>This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0. If a copy
 * of the MPL was not distributed with this file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */
package org.apache.fineract.infrastructure.report.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Who may run a BIRT report: Apache Fineract's report grants ({@code READ_<report>}, {@code
 * REPORTING_SUPER_USER}, {@code ALL_FUNCTIONS_READ}) enforced against users that hold exactly one
 * of them, on a real server with the plugin installed.
 *
 * <p>Test-plan cases SEC-02 to SEC-05. Tests for known defects are {@link Disabled} with the
 * defect id; remove the annotation when the defect is fixed.
 */
@DisplayName("BIRT report run permissions")
class BirtReportPermissionsIntegrationTest extends BirtIntegrationTestBase {

    private static final String STATIC_REPORT = "Integration_Test_Report";
    private static final String LOANS_REPORT = "Active_Loans_Details";
    private static final Map<String, String> PDF = Map.of("output-type", "PDF");
    private static final Map<String, String> LOANS_CSV = Map.of(
            "output-type", "CSV",
            "R_branch", "1",
            "R_loanOfficer", "-1",
            "R_currencyId", "-1",
            "R_loanProductId", "-1",
            "R_fundId", "-1",
            "R_loanPurposeId", "-1");

    private static String staticReportReader;
    private static String reportingSuperUser;
    private static String readEverything;
    private static String noReportGrant;

    @BeforeAll
    static void createUsers() {
        FineractApi.registerBirtReport(STATIC_REPORT);
        staticReportReader = FineractApi.createUser("birt_perm_reader", 1, List.of("READ_" + STATIC_REPORT));
        reportingSuperUser = FineractApi.createUser("birt_perm_super", 1, List.of("REPORTING_SUPER_USER"));
        readEverything = FineractApi.createUser("birt_perm_readall", 1, List.of("ALL_FUNCTIONS_READ"));
        noReportGrant = FineractApi.createUser("birt_perm_none", 1, List.of("READ_CLIENT"));
    }

    @Test
    @DisplayName("SEC-02: READ_<report> lets the user run that report")
    void readGrantAllowsTheReport() {
        FineractApi.runReport(DEFAULT_TENANT, staticReportReader, STATIC_REPORT, PDF)
                .then()
                .statusCode(200);
    }

    @Test
    @DisplayName("SEC-05: READ_<report> does not reach another report")
    void readGrantDoesNotReachAnotherReport() {
        FineractApi.runReport(DEFAULT_TENANT, staticReportReader, LOANS_REPORT, LOANS_CSV)
                .then()
                .statusCode(403);
    }

    @Test
    @DisplayName("SEC-03: REPORTING_SUPER_USER runs any report")
    void reportingSuperUserRunsAnyReport() {
        FineractApi.runReport(DEFAULT_TENANT, reportingSuperUser, STATIC_REPORT, PDF)
                .then()
                .statusCode(200);
        FineractApi.runReport(DEFAULT_TENANT, reportingSuperUser, LOANS_REPORT, LOANS_CSV)
                .then()
                .statusCode(200);
    }

    @Test
    @DisplayName("Outside the test plan: ALL_FUNCTIONS_READ runs reports")
    void readEverythingRunsReports() {
        FineractApi.runReport(DEFAULT_TENANT, readEverything, LOANS_REPORT, LOANS_CSV)
                .then()
                .statusCode(200);
    }

    @Test
    @DisplayName("SEC-04: a user without a report grant gets 403 and no report")
    void userWithoutGrantIsRefused() {
        io.restassured.response.Response response =
                FineractApi.runReport(DEFAULT_TENANT, noReportGrant, STATIC_REPORT, PDF);

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.contentType()).doesNotStartWith("application/pdf");
    }

    @Test
    @Disabled("BUG-17: the plugin registers Active_Loans_Details without a READ_Active_Loans_Details permission,"
            + " so the report cannot be granted to a role on its own")
    @DisplayName("SEC-02: READ_Active_Loans_Details exists and can be granted")
    void activeLoansReadPermissionExists() {
        assertThat(FineractApi.sql("SELECT count(*) FROM m_permission WHERE code = 'READ_" + LOANS_REPORT + "'"))
                .isEqualTo("1");

        String loansReader = FineractApi.createUser("birt_perm_loans", 1, List.of("READ_" + LOANS_REPORT));
        FineractApi.runReport(DEFAULT_TENANT, loansReader, LOANS_REPORT, LOANS_CSV)
                .then()
                .statusCode(200);
    }
}
