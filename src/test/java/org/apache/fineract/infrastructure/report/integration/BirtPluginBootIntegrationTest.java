/**
 * Copyright since 2026 Mifos Initiative
 *
 * <p>This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0. If a copy
 * of the MPL was not distributed with this file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */
package org.apache.fineract.infrastructure.report.integration;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.restassured.RestAssured;
import io.restassured.config.SSLConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.Container;

class BirtPluginBootIntegrationTest extends BirtIntegrationTestBase {

    @BeforeEach
    void setupRestAssured() {

        RestAssured.baseURI = "https://localhost";
        RestAssured.port = getFineractPort();

        RestAssured.config =
                RestAssured.config().sslConfig(SSLConfig.sslConfig().relaxedHTTPSValidation());
    }

    @Test
    @DisplayName("Apache Fineract should boot successfully with the BIRT plugin loaded")
    void fineractBootsSuccessfully() {

        given().when()
                .get("/fineract-provider/actuator/health")
                .then()
                .statusCode(200)
                .body("status", equalTo("UP"));
    }

    @Test
    @DisplayName("The migrations register no reports_dir, so MIFOS_BIRT_REPORTS_PATH decides")
    void migrationsLeaveTheReportsDirectoryToTheConfiguredPath() throws Exception {
        for (String database : new String[] {DEFAULT_TENANT_DB, SECOND_TENANT_DB}) {
            final Container.ExecResult result = execPostgres(
                    "psql",
                    "-U",
                    "postgres",
                    "-d",
                    database,
                    "-tAc",
                    "SELECT COUNT(*) FROM c_external_service_properties p"
                            + " JOIN c_external_service s ON p.external_service_id = s.id"
                            + " WHERE s.name = 'BIRT' AND p.name = 'reports_dir'");

            assertEquals(0, result.getExitCode(), result.getStderr());
            assertEquals("0", result.getStdout().trim(), "reports_dir registered in " + database);
        }
    }
}
