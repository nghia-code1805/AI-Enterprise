package vn.mep.platform.internal.iam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Bảng cặp tách nhiệm (mục 10.3) đúng dạng và logic xung đột; mã quyền theo mẫu của mục 10.1 và tám hành động. */
class DutyPairsTest {

    private static final Pattern PERMISSION_CODE =
            Pattern.compile("^[a-z]+[.][a-z]+(-[a-z]+)*:(read|create|update|approve|cancel|export|post|reopen)$");

    @Test
    void everyPairHasUniqueCodeAndWellFormedPermissionCodes() {
        Set<String> codes = new HashSet<>();
        for (DutyPair pair : DutyPairs.ALL) {
            assertThat(codes.add(pair.code()))
                    .as("mã cặp %s không trùng", pair.code())
                    .isTrue();
            assertThat(pair.code()).startsWith("SOD-").hasSizeLessThanOrEqualTo(60);
            assertThat(pair.title()).isNotBlank();
            assertThat(pair.left())
                    .allMatch(code -> PERMISSION_CODE.matcher(code).matches());
            assertThat(pair.right())
                    .allMatch(code -> PERMISSION_CODE.matcher(code).matches());
        }
        assertThat(DutyPairs.ALL).hasSize(11);
    }

    @Test
    void conflictNeedsAPermissionFromEachSide() {
        DutyPair payroll = DutyPairs.PAYROLL;

        assertThat(payroll.conflictsWith(Set.of("hr.payroll:create"))).isFalse();
        assertThat(payroll.conflictsWith(Set.of("hr.payroll:approve"))).isFalse();
        assertThat(payroll.conflictsWith(Set.of("hr.payroll:create", "hr.payroll:approve")))
                .isTrue();
        assertThat(payroll.conflictsWith(Set.of("hr.payroll:update", "hr.payroll:approve")))
                .isTrue();
        assertThat(payroll.conflictsWith(Set.of("hr.payroll:create", "finance.payment:approve")))
                .as("người tính lương không duyệt phiếu chi trả lương")
                .isTrue();
        assertThat(DutyPairs.conflictsOf(Set.of("hr.employee-bank-account:update", "finance.payment:approve")))
                .extracting(DutyPair::code)
                .containsExactly("SOD-EMPLOYEE-BANK-PAYMENT");
        assertThat(DutyPairs.conflictsOf(Set.of("hr.time-clock:update", "hr.timesheet:approve")))
                .extracting(DutyPair::code)
                .containsExactly("SOD-TIME-CLOCK");
        assertThat(DutyPairs.conflictsOf(
                        Set.of("manufacturing.station-work:create", "manufacturing.operation-report:create")))
                .extracting(DutyPair::code)
                .containsExactly("SOD-STATION");
        assertThat(DutyPairs.conflictsOf(Set.of("hr.employee-pin:update", "manufacturing.operation-report:approve")))
                .extracting(DutyPair::code)
                .containsExactly("SOD-STATION-PIN");
        assertThat(payroll.conflictsWith(Set.of("hr.salary:read", "sales.order:approve")))
                .isFalse();
    }

    @Test
    void conflictsOfListsEveryPairTheCodesBreak() {
        Set<String> codes = Set.of(
                "masterdata.supplier-bank-account:update",
                "finance.payment:approve",
                "hr.payroll:create",
                "hr.payroll:approve",
                "sales.order:read");

        assertThat(DutyPairs.conflictsOf(codes))
                .extracting(DutyPair::code)
                .containsExactly("SOD-SUPPLIER-BANK-PAYMENT", "SOD-PAYROLL");
        assertThat(DutyPairs.conflictsOf(Set.of("masterdata.customer-bank-account:update", "finance.payment:approve")))
                .extracting(DutyPair::code)
                .containsExactly("SOD-CUSTOMER-BANK-PAYMENT");
        assertThat(DutyPairs.conflictsOf(Set.of())).isEmpty();
    }

    @Test
    void sidesMustBeNonEmptyAndDisjoint() {
        assertThatIllegalArgumentException().isThrownBy(() -> new DutyPair("X", "x", List.of(), List.of("a.b:read")));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new DutyPair("X", "x", List.of("a.b:read"), List.of("a.b:read")));
    }
}
