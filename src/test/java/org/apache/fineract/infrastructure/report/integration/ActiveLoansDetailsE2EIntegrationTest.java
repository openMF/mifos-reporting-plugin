/**
 * Copyright since 2026 Mifos Initiative
 *
 * <p>This Source Code Form is subject to the terms of the Mozilla Public License, v. 2.0. If a copy
 * of the MPL was not distributed with this file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */
package org.apache.fineract.infrastructure.report.integration;

import static org.assertj.core.api.Assertions.assertThat;

import io.restassured.response.Response;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.fineract.infrastructure.report.integration.FineractTestData.LoanTerms;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Active_Loans_Details end to end: loans booked through Apache Fineract's API, the report run
 * through {@code /runreports} with the plugin installed, and the rows read back out of the file.
 *
 * <p>The portfolio is built so that every filter excludes at least one loan:
 *
 * <pre>
 * Head Office
 * +-- Branch A      officer A   client Anna   L1 active  USD fund A  Business   1000
 * |                             client Olena  L6 active  USD fund A  Business    500  (Cyrillic name)
 * |                             client Anna   L4 approved only, never disbursed
 * |   `-- Sub-branch A1         client Petro  L2 active  USD fund B  Education  2000, 300 repaid
 * `-- Branch B      officer B   client Bohdan L3 active  EUR fund A  Business   3000
 *                               client Bohdan L5 disbursed and repaid in full: closed
 * </pre>
 *
 * <p>Test-plan cases PRM-01 to PRM-05, PRM-09, FMT-04, FMT-11, FMT-13, SEC-06 to SEC-08 and
 * TEN-04. Tests for known defects are {@link Disabled} with the defect id; remove the annotation
 * when the defect is fixed.
 */
@DisplayName("Active_Loans_Details end to end")
class ActiveLoansDetailsE2EIntegrationTest extends BirtIntegrationTestBase {

    private static final String REPORT = "Active_Loans_Details";
    private static final String DATE = "01 February 2025";
    /**
     * A Ukrainian client name, written as Unicode escapes so the source stays ASCII. It contains the
     * letters i (U+0456) and ye (U+0454), which only Ukrainian uses, so a font that lacks them shows.
     */
    private static final String CYRILLIC_FIRST_NAME = "\u041e\u043b\u0435\u043d\u0430";

    private static final String CYRILLIC_LAST_NAME = "\u041a\u043b\u0456\u0454\u043d\u0442\u043a\u0430";
    private static final String CYRILLIC_CLIENT = CYRILLIC_FIRST_NAME + " " + CYRILLIC_LAST_NAME;

    private static long branchA;
    private static long branchB;
    private static long officerB;
    private static long productEur;
    private static long fundB;
    private static long purposeEducation;

    private static String l1;
    private static String l2;
    private static String l3;
    private static String l4;
    private static String l5;
    private static String l6;
    private static long l2Id;

    private static String branchAUser;

    @BeforeAll
    static void bookPortfolio() {
        branchA = FineractTestData.office("E2E Branch A", 1);
        long subBranchA1 = FineractTestData.office("E2E Sub-branch A1", branchA);
        branchB = FineractTestData.office("E2E Branch B", 1);

        long officerA = FineractTestData.loanOfficer(branchA, "Oksana", "OfficerA");
        officerB = FineractTestData.loanOfficer(branchB, "Bohdan", "OfficerB");

        FineractTestData.allowCurrencies("USD", "EUR");
        long fundA = FineractTestData.fund("E2E Fund A");
        fundB = FineractTestData.fund("E2E Fund B");
        long purposeBusiness = FineractTestData.loanPurpose("E2E Business");
        purposeEducation = FineractTestData.loanPurpose("E2E Education");
        long productUsd = FineractTestData.loanProduct("E2E Product USD", "EU1", "USD", fundA);
        productEur = FineractTestData.loanProduct("E2E Product EUR", "EE1", "EUR", fundA);

        long anna = FineractTestData.client(branchA, "Anna", "Active");
        long olena = FineractTestData.client(branchA, CYRILLIC_FIRST_NAME, CYRILLIC_LAST_NAME);
        long petro = FineractTestData.client(subBranchA1, "Petro", "Partial");
        long bohdan = FineractTestData.client(branchB, "Bohdan", "Branchb");

        long l1Id = FineractTestData.activeLoan(
                new LoanTerms(anna, productUsd, officerA, fundA, purposeBusiness, new BigDecimal("1000")), DATE);
        l2Id = FineractTestData.activeLoan(
                new LoanTerms(petro, productUsd, officerA, fundB, purposeEducation, new BigDecimal("2000")), DATE);
        FineractTestData.repay(l2Id, "01 March 2025", new BigDecimal("300"));
        long l3Id = FineractTestData.activeLoan(
                new LoanTerms(bohdan, productEur, officerB, fundA, purposeBusiness, new BigDecimal("3000")), DATE);
        long l4Id = FineractTestData.applyForLoan(
                new LoanTerms(anna, productUsd, officerA, fundA, purposeBusiness, new BigDecimal("700")), DATE);
        FineractTestData.approve(l4Id, DATE);
        long l5Id = FineractTestData.activeLoan(
                new LoanTerms(bohdan, productEur, officerB, fundA, purposeBusiness, new BigDecimal("400")), DATE);
        FineractTestData.repay(l5Id, "01 March 2025", FineractTestData.summary(l5Id, "totalOutstanding"));
        long l6Id = FineractTestData.activeLoan(
                new LoanTerms(olena, productUsd, officerA, fundA, purposeBusiness, new BigDecimal("500")), DATE);

        l1 = FineractTestData.accountNo(l1Id);
        l2 = FineractTestData.accountNo(l2Id);
        l3 = FineractTestData.accountNo(l3Id);
        l4 = FineractTestData.accountNo(l4Id);
        l5 = FineractTestData.accountNo(l5Id);
        l6 = FineractTestData.accountNo(l6Id);

        // READ_Active_Loans_Details cannot be granted (BUG-17), so the branch user gets the
        // reporting grant; what limits them to their branch is their office, which is the point.
        branchAUser = FineractApi.createUser("e2e_branch_a", branchA, List.of("REPORTING_SUPER_USER"));
    }

    private static Map<String, String> filters(String... overrides) {
        Map<String, String> params = new HashMap<>(Map.of(
                "R_branch", "1",
                "R_loanOfficer", "-1",
                "R_currencyId", "-1",
                "R_loanProductId", "-1",
                "R_fundId", "-1",
                "R_loanPurposeId", "-1"));
        for (int i = 0; i < overrides.length; i += 2) {
            params.put(overrides[i], overrides[i + 1]);
        }
        return params;
    }

    private static Response run(String authorization, String outputType, Map<String, String> filters) {
        Map<String, String> query = new HashMap<>(filters);
        query.put("output-type", outputType);
        Response response = FineractApi.runReport(DEFAULT_TENANT, authorization, REPORT, query);
        assertThat(response.statusCode()).as(response.asString()).isEqualTo(200);
        return response;
    }

    /** The report as CSV rows, header first, each row keyed by the header. */
    private static List<Map<String, String>> csv(String authorization, Map<String, String> filters) {
        List<List<String>> lines =
                Csv.parse(new String(run(authorization, "CSV", filters).asByteArray(), StandardCharsets.UTF_8));
        List<String> header = lines.get(0);
        List<Map<String, String>> rows = new ArrayList<>();
        for (List<String> line : lines.subList(1, lines.size())) {
            Map<String, String> row = new HashMap<>();
            for (int i = 0; i < header.size() && i < line.size(); i++) {
                row.put(header.get(i).trim(), line.get(i).trim());
            }
            if (!row.getOrDefault("Loan Account No.", "").isEmpty()) {
                rows.add(row);
            }
        }
        return rows;
    }

    private static List<Map<String, String>> csv(Map<String, String> filters) {
        return csv(FineractApi.SUPER_USER, filters);
    }

    private static List<String> accounts(List<Map<String, String>> rows) {
        return rows.stream().map(row -> row.get("Loan Account No.")).toList();
    }

    private static Map<String, String> row(List<Map<String, String>> rows, String account) {
        return rows.stream()
                .filter(r -> account.equals(r.get("Loan Account No.")))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No row for loan " + account + " in " + rows));
    }

    @Test
    @DisplayName("PRM-01: an active loan is listed with its client, product, fund and amount")
    void activeLoanIsListed() {
        Map<String, String> row = row(csv(filters()), l1);

        assertThat(row.get("Client")).isEqualTo("Anna Active");
        assertThat(row.get("Product")).isEqualTo("E2E Product USD");
        assertThat(row.get("Fund")).isEqualTo("E2E Fund A");
        assertThat(row.get("Loan Officer")).contains("OfficerA");
        assertThat(new BigDecimal(row.get("Loan Amount"))).isEqualByComparingTo("1000");
    }

    @Test
    @DisplayName("PRM-05: only active loans are listed, not approved or closed ones")
    void onlyActiveLoansAreListed() {
        assertThat(accounts(csv(filters()))).contains(l1, l2, l3, l6).doesNotContain(l4, l5);
    }

    @Test
    @DisplayName("PRM-05: repaid and outstanding principal match Apache Fineract's loan summary")
    void repaidAndOutstandingMatchTheLoan() {
        Map<String, String> row = row(csv(filters()), l2);

        assertThat(new BigDecimal(row.get("Principal Repaid")))
                .isEqualByComparingTo(FineractTestData.summary(l2Id, "principalPaid"));
        assertThat(new BigDecimal(row.get("Principal Outstanding")))
                .isEqualByComparingTo(FineractTestData.summary(l2Id, "principalOutstanding"));
        assertThat(new BigDecimal(row.get("Interest Repaid")))
                .isEqualByComparingTo(FineractTestData.summary(l2Id, "interestPaid"));
    }

    @Test
    @DisplayName("PRM-02: a branch includes its sub-offices and excludes its neighbour")
    void branchIncludesSubOffices() {
        assertThat(accounts(csv(filters("R_branch", String.valueOf(branchA)))))
                .contains(l1, l2, l6)
                .doesNotContain(l3);
    }

    @Test
    @DisplayName("PRM-03: the loan officer filter")
    void loanOfficerFilter() {
        assertThat(accounts(csv(filters("R_loanOfficer", String.valueOf(officerB)))))
                .containsExactly(l3);
    }

    @Test
    @DisplayName("PRM-03: the currency filter")
    void currencyFilter() {
        assertThat(accounts(csv(filters("R_currencyId", "EUR")))).containsExactly(l3);
    }

    @Test
    @DisplayName("PRM-03: the product filter")
    void productFilter() {
        assertThat(accounts(csv(filters("R_loanProductId", String.valueOf(productEur)))))
                .containsExactly(l3);
    }

    @Test
    @DisplayName("PRM-03: the fund filter")
    void fundFilter() {
        assertThat(accounts(csv(filters("R_fundId", String.valueOf(fundB))))).containsExactly(l2);
    }

    @Test
    @DisplayName("PRM-03: the loan purpose filter")
    void purposeFilter() {
        assertThat(accounts(csv(filters("R_loanPurposeId", String.valueOf(purposeEducation)))))
                .containsExactly(l2);
    }

    @Test
    @DisplayName("PRM-04: filters that match nothing give an empty report, not an error")
    void noMatchIsEmpty() {
        assertThat(csv(filters("R_currencyId", "EUR", "R_fundId", String.valueOf(fundB))))
                .isEmpty();
    }

    @Test
    @DisplayName("FMT-13: PDF, CSV and XLSX list the same loans")
    void formatsAgree() throws Exception {
        List<String> csvAccounts = accounts(csv(filters()));

        String pdfText;
        try (PDDocument pdf =
                Loader.loadPDF(run(FineractApi.SUPER_USER, "PDF", filters()).asByteArray())) {
            pdfText = new PDFTextStripper().getText(pdf);
        }
        List<String> xlsxCells = new ArrayList<>();
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(
                run(FineractApi.SUPER_USER, "XLSX", filters()).asByteArray()))) {
            for (Sheet sheet : workbook) {
                for (Row row : sheet) {
                    for (Cell cell : row) {
                        xlsxCells.add(cellText(cell));
                    }
                }
            }
        }

        assertThat(csvAccounts).isNotEmpty();
        for (String account : csvAccounts) {
            assertThat(pdfText).as("PDF lists " + account).contains(account);
            assertThat(xlsxCells).as("XLSX lists " + account).contains(account);
        }
        assertThat(pdfText).doesNotContain(l4).doesNotContain(l5);
    }

    /** The cell's own value: account numbers are text cells, so no number format is applied. */
    private static String cellText(Cell cell) {
        return switch (cell.getCellType()) {
            case STRING -> cell.getStringCellValue().trim();
            case NUMERIC -> String.valueOf(cell.getNumericCellValue());
            case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
            default -> "";
        };
    }

    @Test
    @DisplayName("FMT-04: a Cyrillic client name survives the CSV as UTF-8")
    void cyrillicNameInCsv() {
        assertThat(row(csv(filters()), l6).get("Client")).isEqualTo(CYRILLIC_CLIENT);
    }

    @Test
    @Disabled("BUG-16: Active_Loans_Details uses the generic sans-serif font, which is not mapped to Noto Sans;"
            + " with mifos.birt.fonts-path set, a Cyrillic client name is dropped from the PDF entirely")
    @DisplayName("FMT-11: a Cyrillic client name is readable in the PDF")
    void cyrillicNameInPdf() throws Exception {
        try (PDDocument pdf =
                Loader.loadPDF(run(FineractApi.SUPER_USER, "PDF", filters()).asByteArray())) {
            assertThat(new PDFTextStripper().getText(pdf)).contains(CYRILLIC_CLIENT);
        }
    }

    @Test
    @DisplayName("SEC-06: a branch user asking for Head Office sees only their branch")
    void branchUserSeesOnlyTheirBranch() {
        assertThat(accounts(csv(branchAUser, filters("R_branch", "1"))))
                .contains(l1, l2, l6)
                .doesNotContain(l3);
    }

    @Test
    @DisplayName("SEC-07: a branch user asking for another branch sees none of its loans")
    void branchUserCannotReachAnotherBranch() {
        Map<String, String> query = filters("R_branch", String.valueOf(branchB));
        query.put("output-type", "CSV");
        Response response = FineractApi.runReport(DEFAULT_TENANT, branchAUser, REPORT, query);

        if (response.statusCode() == 200) {
            // The report itself must have rendered: an empty body would also lack l3.
            assertThat(response.asString()).contains("Loan Account No.").doesNotContain(l3);
        } else {
            assertThat(response.statusCode()).isEqualTo(403);
        }
    }

    @Test
    @DisplayName("PRM-09: a branch user cannot widen their view with R_userhierarchy")
    void userHierarchyCannotBeOverridden() {
        assertThat(accounts(csv(branchAUser, filters("R_branch", "1", "R_userhierarchy", "."))))
                .contains(l1, l2, l6)
                .doesNotContain(l3);
    }

    @Test
    @DisplayName("SEC-08: running the report changes no data")
    void reportChangesNothing() {
        String counts =
                "SELECT (SELECT count(*) FROM m_loan) || ',' || (SELECT count(*) FROM m_portfolio_command_source)"
                        + " || ',' || (SELECT coalesce(sum(principal_outstanding_derived), 0) FROM m_loan)";
        String before = FineractApi.sql(counts);

        csv(filters());
        run(FineractApi.SUPER_USER, "PDF", filters());

        assertThat(FineractApi.sql(counts)).isEqualTo(before);
    }

    @Test
    @DisplayName("TEN-04: the second tenant sees none of the default tenant's loans")
    void secondTenantSeesOnlyItsOwnData() {
        Map<String, String> query = filters();
        query.put("output-type", "CSV");
        Response response = FineractApi.runReport(SECOND_TENANT, FineractApi.SUPER_USER, REPORT, query);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.asString()).doesNotContain("Anna Active").doesNotContain("E2E Product USD");
    }

    /** A small RFC 4180 reader: quoted fields, doubled quotes, commas and line breaks inside quotes. */
    static final class Csv {

        private Csv() {}

        static List<List<String>> parse(String text) {
            List<List<String>> rows = new ArrayList<>();
            List<String> row = new ArrayList<>();
            StringBuilder field = new StringBuilder();
            boolean quoted = false;
            String body = text.startsWith("\uFEFF") ? text.substring(1) : text;
            for (int i = 0; i < body.length(); i++) {
                char c = body.charAt(i);
                if (quoted) {
                    if (c == '"' && i + 1 < body.length() && body.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else if (c == '"') {
                        quoted = false;
                    } else {
                        field.append(c);
                    }
                } else if (c == '"') {
                    quoted = true;
                } else if (c == ',') {
                    row.add(field.toString());
                    field.setLength(0);
                } else if (c == '\n' || c == '\r') {
                    if (c == '\r' && i + 1 < body.length() && body.charAt(i + 1) == '\n') {
                        i++;
                    }
                    row.add(field.toString());
                    field.setLength(0);
                    if (row.stream().anyMatch(value -> !value.isBlank())) {
                        rows.add(row);
                    }
                    row = new ArrayList<>();
                } else {
                    field.append(c);
                }
            }
            row.add(field.toString());
            if (row.stream().anyMatch(value -> !value.isBlank())) {
                rows.add(row);
            }
            return rows;
        }
    }
}
