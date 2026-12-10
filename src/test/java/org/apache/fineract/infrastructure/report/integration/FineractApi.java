/**
 * Copyright since 2026 Mifos Initiative
 *
 * <p>This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0. If a copy
 * of the MPL was not distributed with this file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */
package org.apache.fineract.infrastructure.report.integration;

import static io.restassured.RestAssured.given;

import io.restassured.builder.RequestSpecBuilder;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.testcontainers.containers.Container;

/**
 * The calls the API-level and end-to-end tests make against the Apache Fineract container started
 * by {@link BirtIntegrationTestBase}: running a report, registering one, creating users with exact
 * grants, and reading the tenant database directly.
 *
 * <p>One place for these keeps the tests about reports rather than about HTTP plumbing, and keeps
 * the login, the report registration and the user setup from being copied into every test class.
 */
final class FineractApi {

    static final String API = "/fineract-provider/api/v1";
    static final String SUPER_USER = basicAuth("mifos", "password");
    static final String DATE_FORMAT = "dd MMMM yyyy";

    private FineractApi() {}

    static String basicAuth(String username, String password) {
        return "Basic "
                + Base64.getEncoder().encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    static RequestSpecification spec(String tenant, String authorization) {
        RequestSpecBuilder builder = new RequestSpecBuilder()
                .setBaseUri("https://" + BirtIntegrationTestBase.FINERACT.getHost() + ":"
                        + BirtIntegrationTestBase.getFineractPort())
                .setRelaxedHTTPSValidation()
                .addHeader("Fineract-Platform-TenantId", tenant);
        if (authorization != null) {
            builder.addHeader("Authorization", authorization);
        }
        return builder.build();
    }

    static RequestSpecification superUser() {
        return spec(BirtIntegrationTestBase.DEFAULT_TENANT, SUPER_USER);
    }

    /**
     * {@code GET /runreports/{report}} with the given query parameters. {@code locale} and {@code
     * dateFormat} default to the values the web app sends; pass them to override.
     */
    static Response runReport(String tenant, String authorization, String report, Map<String, String> query) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("locale", "en");
        params.put("dateFormat", DATE_FORMAT);
        params.putAll(query);
        return given().spec(spec(tenant, authorization))
                .queryParams(params)
                .when()
                .get(API + "/runreports/" + report);
    }

    static Response runReport(String report, Map<String, String> query) {
        return runReport(BirtIntegrationTestBase.DEFAULT_TENANT, SUPER_USER, report, query);
    }

    /** Runs SQL in a tenant database through psql in the PostgreSQL container and returns its output. */
    static String sql(String database, String sql) {
        Container.ExecResult result =
                BirtIntegrationTestBase.execPostgres("psql", "-U", "postgres", "-d", database, "-At", "-c", sql);
        if (result.getExitCode() != 0) {
            throw new IllegalStateException("psql failed on " + database + ": " + result.getStderr());
        }
        return result.getStdout().trim();
    }

    static String sql(String sql) {
        return sql(BirtIntegrationTestBase.DEFAULT_TENANT_DB, sql);
    }

    /**
     * Registers a BIRT report in {@code stretchy_report} together with its {@code READ_<name>}
     * permission, the way Apache Fineract does when a report is created through its API. Idempotent.
     */
    static void registerBirtReport(String database, String reportName) {
        String name = reportName.replace("'", "''");
        sql(
                database,
                "INSERT INTO stretchy_report (report_name, report_type, report_category, report_sql, description,"
                        + " core_report, use_report)"
                        + " SELECT '" + name + "', 'BIRT', 'Loan', '', 'Registered by an integration test', false, true"
                        + " WHERE NOT EXISTS (SELECT 1 FROM stretchy_report WHERE report_name = '" + name + "');"
                        + "UPDATE stretchy_report SET report_type = 'BIRT' WHERE report_name = '" + name + "';"
                        + "INSERT INTO m_permission (grouping, code, entity_name, action_name, can_maker_checker)"
                        + " SELECT 'report', 'READ_" + name + "', '" + name + "', 'READ', false"
                        + " WHERE NOT EXISTS (SELECT 1 FROM m_permission WHERE code = 'READ_" + name + "');");
    }

    static void registerBirtReport(String reportName) {
        registerBirtReport(BirtIntegrationTestBase.DEFAULT_TENANT_DB, reportName);
    }

    /**
     * Creates a role holding exactly {@code permissions} and a user in it, attached to {@code
     * officeId}, and returns the user's Basic auth header.
     */
    static String createUser(String username, long officeId, List<String> permissions) {
        // Fineract's policy: 12-50 characters, upper, lower, digit, special, no repeated neighbours.
        // Built from the username it broke on names such as "readall"; a fixed one cannot.
        final String password = "Birt-Report-Test-7q!";

        int roleId = given().spec(superUser())
                .contentType(ContentType.JSON)
                .body(Map.of("name", username + "_role", "description", "BIRT integration test role"))
                .when()
                .post(API + "/roles")
                .then()
                .statusCode(200)
                .extract()
                .path("resourceId");

        if (!permissions.isEmpty()) {
            Map<String, Boolean> grants = permissions.stream().collect(Collectors.toMap(code -> code, code -> true));
            given().spec(superUser())
                    .contentType(ContentType.JSON)
                    .body(Map.of("permissions", grants))
                    .when()
                    .put(API + "/roles/" + roleId + "/permissions")
                    .then()
                    .statusCode(200);
        }

        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", username);
        user.put("firstname", "Birt");
        user.put("lastname", "Tester");
        user.put("email", username + "@example.com");
        user.put("officeId", officeId);
        user.put("roles", List.of(roleId));
        user.put("sendPasswordToEmail", false);
        user.put("password", password);
        user.put("repeatPassword", password);
        given().spec(superUser())
                .contentType(ContentType.JSON)
                .body(user)
                .when()
                .post(API + "/users")
                .then()
                .statusCode(200);

        return basicAuth(username, password);
    }
}
