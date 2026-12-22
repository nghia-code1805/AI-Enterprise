package vn.mep.accounting.internal.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import vn.mep.accounting.internal.account.AccountReportTag;

/** Mẫu báo cáo tài chính (ADR 0043, mục 3): mọi tài khoản lá loại 1–4 của Phụ lục II nằm đúng một chỉ tiêu B01 ở mỗi bên số dư. */
class StatementTemplatesTest {

    private static final List<String> SPECIAL_PREFIXES = List.of("4211", "4212", "5", "6", "7", "8", "9");

    @Test
    void everyCatalogLeafOfClassesOneToFourFallsInExactlyOneB01LineOnEachSide() throws IOException {
        List<String> problems = new ArrayList<>();
        assertThat(catalogLeaves()).hasSizeGreaterThan(150).contains("111", "33311", "41111", "4212");
        for (String code : catalogLeaves()) {
            if (!"1234".contains(code.substring(0, 1))) {
                continue;
            }
            List<@Nullable AccountReportTag> tags = new ArrayList<>();
            tags.add(null);
            for (AccountReportTag tag : AccountReportTag.values()) {
                if (tag.allowedFor(code)) {
                    tags.add(tag);
                }
            }
            for (AccountReportTag tag : tags) {
                for (boolean debit : new boolean[] {true, false}) {
                    List<String> lines = coveringLines(code, tag, debit);
                    boolean special = SPECIAL_PREFIXES.stream().anyMatch(code::startsWith);
                    int expected = special ? 0 : 1;
                    if (lines.size() != expected) {
                        problems.add(code + " nhãn " + tag + (debit ? " dư Nợ" : " dư Có") + " → " + lines);
                    }
                }
            }
        }
        assertThat(problems).isEmpty();
    }

    @Test
    void resultAccountsAreNotReadByAnyB01LedgerLine() throws IOException {
        // Loại 5–9 và 421 chỉ vào 421a, 421b (ADR 0043, mục 5), không qua công thức sổ cái nào khác.
        for (String code : catalogLeaves()) {
            if (SPECIAL_PREFIXES.stream().anyMatch(code::startsWith)) {
                assertThat(coveringLines(code, null, true)).as(code).isEmpty();
                assertThat(coveringLines(code, null, false)).as(code).isEmpty();
            }
        }
    }

    @Test
    void codesAreUniqueAndSumsReferToExistingLines() {
        for (FinancialStatementForm form : FinancialStatementForm.values()) {
            List<StatementLine> lines = StatementTemplates.of(form);
            Set<String> codes = new HashSet<>();
            for (StatementLine line : lines) {
                if (!line.isHeading()) {
                    assertThat(codes.add(line.code()))
                            .as(form + " " + line.code())
                            .isTrue();
                }
            }
            for (StatementLine line : lines) {
                if (line.formula() instanceof StatementFormula.Sum sum) {
                    for (StatementFormula.Ref ref : sum.refs()) {
                        assertThat(codes).as(form + " " + line.code()).contains(ref.code());
                    }
                }
            }
        }
    }

    @Test
    void b03UsesEveryCashFlowCodeTheClassifierProduces() {
        Set<String> cashLines = new HashSet<>();
        for (StatementLine line : StatementTemplates.B03) {
            if (line.formula() instanceof StatementFormula.Cash cash) {
                cashLines.add(cash.flowCode());
            }
        }
        for (CashFlowClassifier.Rule rule : CashFlowClassifier.RULES) {
            assertThat(cashLines).as(rule.prefix()).contains(rule.inflow(), rule.outflow());
        }
        assertThat(cashLines).contains(CashFlowClassifier.OTHER_IN, CashFlowClassifier.OTHER_OUT);
    }

    private static List<String> coveringLines(String code, @Nullable AccountReportTag tag, boolean debit) {
        List<String> result = new ArrayList<>();
        for (StatementLine line : StatementTemplates.B01) {
            if (line.formula() instanceof StatementFormula.Ledger ledger) {
                for (StatementFormula.Term term : ledger.terms()) {
                    boolean side = debit
                            ? term.measure().coversDebit()
                            : term.measure().coversCredit();
                    if (side && term.selector().matches(code, tag)) {
                        result.add(line.code());
                    }
                }
            }
        }
        return result;
    }

    /** Lá của danh mục TT99 (số hiệu không là tiền tố của số hiệu nào khác), từ bản ghim của {@code SystemAccountCatalogIT}. */
    static List<String> catalogLeaves() throws IOException {
        List<String> codes = new ArrayList<>();
        try (InputStream in =
                Objects.requireNonNull(StatementTemplatesTest.class.getResourceAsStream("/tt99/phu-luc-ii.csv"))) {
            for (String row : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
                if (!row.isBlank() && !row.startsWith("#")) {
                    codes.add(row.split(";")[0].strip());
                }
            }
        }
        return codes.stream()
                .filter(c -> codes.stream().noneMatch(o -> !o.equals(c) && o.startsWith(c)))
                .toList();
    }
}
