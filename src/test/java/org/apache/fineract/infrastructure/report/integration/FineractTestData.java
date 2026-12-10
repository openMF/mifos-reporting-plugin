/**
 * Copyright since 2026 Mifos Initiative
 *
 * <p>This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0. If a copy
 * of the MPL was not distributed with this file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */
package org.apache.fineract.infrastructure.report.integration;

import static io.restassured.RestAssured.given;

import io.restassured.http.ContentType;
import io.restassured.path.json.JsonPath;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Creates business data in the default tenant through Apache Fineract's own REST API, so the
 * end-to-end tests run reports over loans that Apache Fineract itself booked: its schedules, its
 * derived totals and its office hierarchy, rather than rows inserted behind its back.
 *
 * <p>Every call asserts HTTP 200, so a payload Apache Fineract stops accepting fails the setup with
 * the server's own message instead of producing an empty report later.
 */
final class FineractTestData {

    static final String DATE_FORMAT = FineractApi.DATE_FORMAT;
    static final String SINCE = "01 January 2024";

    private FineractTestData() {}

    private static JsonPath post(String path, Map<String, Object> body) {
        Map<String, Object> payload = new LinkedHashMap<>(body);
        payload.putIfAbsent("locale", "en");
        payload.putIfAbsent("dateFormat", DATE_FORMAT);
        return given().spec(FineractApi.superUser())
                .contentType(ContentType.JSON)
                .body(payload)
                .when()
                .post(FineractApi.API + path)
                .then()
                .statusCode(200)
                .extract()
                .jsonPath();
    }

    private static JsonPath get(String path) {
        return given().spec(FineractApi.superUser())
                .when()
                .get(FineractApi.API + path)
                .then()
                .statusCode(200)
                .extract()
                .jsonPath();
    }

    static long office(String name, long parentId) {
        return post("/offices", Map.of("name", name, "parentId", parentId, "openingDate", SINCE))
                .getLong("resourceId");
    }

    static long loanOfficer(long officeId, String firstname, String lastname) {
        return post(
                        "/staff",
                        Map.of(
                                "officeId", officeId,
                                "firstname", firstname,
                                "lastname", lastname,
                                "isLoanOfficer", true,
                                "isActive", true,
                                "joiningDate", SINCE))
                .getLong("resourceId");
    }

    static void allowCurrencies(String... codes) {
        given().spec(FineractApi.superUser())
                .contentType(ContentType.JSON)
                .body(Map.of("currencies", List.of(codes)))
                .when()
                .put(FineractApi.API + "/currencies")
                .then()
                .statusCode(200);
    }

    static long fund(String name) {
        return given().spec(FineractApi.superUser())
                .contentType(ContentType.JSON)
                .body(Map.of("name", name))
                .when()
                .post(FineractApi.API + "/funds")
                .then()
                .statusCode(200)
                .extract()
                .jsonPath()
                .getLong("resourceId");
    }

    /** Adds a value to the {@code LoanPurpose} code and returns the code value id. */
    static long loanPurpose(String name) {
        List<Map<String, Object>> codes = get("/codes").getList("$");
        long codeId = codes.stream()
                .filter(code -> "LoanPurpose".equals(code.get("name")))
                .map(code -> ((Number) code.get("id")).longValue())
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No LoanPurpose code in this tenant"));
        return given().spec(FineractApi.superUser())
                .contentType(ContentType.JSON)
                .body(Map.of("name", name, "isActive", true))
                .when()
                .post(FineractApi.API + "/codes/" + codeId + "/codevalues")
                .then()
                .statusCode(200)
                .extract()
                .jsonPath()
                .getLong("subResourceId");
    }

    /** A flat-interest, four-month loan product without accounting. */
    static long loanProduct(String name, String shortName, String currency, long fundId) {
        Map<String, Object> product = new LinkedHashMap<>();
        product.put("name", name);
        product.put("shortName", shortName);
        product.put("currencyCode", currency);
        product.put("digitsAfterDecimal", 2);
        product.put("inMultiplesOf", 0);
        product.put("principal", 1000);
        product.put("numberOfRepayments", 4);
        product.put("repaymentEvery", 1);
        product.put("repaymentFrequencyType", 2);
        product.put("interestRatePerPeriod", 12);
        product.put("interestRateFrequencyType", 3);
        product.put("amortizationType", 1);
        product.put("interestType", 0);
        product.put("interestCalculationPeriodType", 1);
        product.put("transactionProcessingStrategyCode", "mifos-standard-strategy");
        product.put("accountingRule", 1);
        product.put("daysInMonthType", 1);
        product.put("daysInYearType", 1);
        product.put("isInterestRecalculationEnabled", false);
        product.put("fundId", fundId);
        return post("/loanproducts", product).getLong("resourceId");
    }

    static long client(long officeId, String firstname, String lastname) {
        return post(
                        "/clients",
                        Map.of(
                                "officeId", officeId,
                                "legalFormId", 1,
                                "firstname", firstname,
                                "lastname", lastname,
                                "active", true,
                                "activationDate", SINCE,
                                "submittedOnDate", SINCE))
                .getLong("resourceId");
    }

    /** What a loan application is made of; the report filters on every one of these. */
    record LoanTerms(
            long clientId, long productId, long loanOfficerId, long fundId, long purposeId, BigDecimal principal) {}

    /** Submits a loan application dated {@code date} and returns the loan id. */
    static long applyForLoan(LoanTerms terms, String date) {
        Map<String, Object> loan = new LinkedHashMap<>();
        loan.put("clientId", terms.clientId());
        loan.put("productId", terms.productId());
        loan.put("principal", terms.principal());
        loan.put("loanTermFrequency", 4);
        loan.put("loanTermFrequencyType", 2);
        loan.put("numberOfRepayments", 4);
        loan.put("repaymentEvery", 1);
        loan.put("repaymentFrequencyType", 2);
        loan.put("interestRatePerPeriod", 12);
        loan.put("amortizationType", 1);
        loan.put("interestType", 0);
        loan.put("interestCalculationPeriodType", 1);
        loan.put("transactionProcessingStrategyCode", "mifos-standard-strategy");
        loan.put("expectedDisbursementDate", date);
        loan.put("submittedOnDate", date);
        loan.put("loanType", "individual");
        loan.put("loanOfficerId", terms.loanOfficerId());
        loan.put("fundId", terms.fundId());
        loan.put("loanPurposeId", terms.purposeId());
        return post("/loans", loan).getLong("loanId");
    }

    static void approve(long loanId, String date) {
        post("/loans/" + loanId + "?command=approve", Map.of("approvedOnDate", date));
    }

    static void disburse(long loanId, String date, BigDecimal amount) {
        post(
                "/loans/" + loanId + "?command=disburse",
                Map.of("actualDisbursementDate", date, "transactionAmount", amount));
    }

    static void repay(long loanId, String date, BigDecimal amount) {
        post(
                "/loans/" + loanId + "/transactions?command=repayment",
                Map.of("transactionDate", date, "transactionAmount", amount));
    }

    /** Submits, approves and disburses a loan on {@code date}: an active loan. */
    static long activeLoan(LoanTerms terms, String date) {
        long loanId = applyForLoan(terms, date);
        approve(loanId, date);
        disburse(loanId, date, terms.principal());
        return loanId;
    }

    /** {@code GET /loans/{id}} as Apache Fineract reports it. */
    static JsonPath loan(long loanId) {
        return get("/loans/" + loanId);
    }

    static String accountNo(long loanId) {
        return loan(loanId).getString("accountNo");
    }

    static BigDecimal summary(long loanId, String field) {
        return new BigDecimal(loan(loanId).getString("summary." + field));
    }
}
