package vn.mep.hr.internal.payroll;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.hr.internal.paycomponent.PayComponentKind;
import vn.mep.hr.internal.paycomponent.SystemPayComponent;
import vn.mep.hr.internal.personnel.CostGroup;

/**
 * Gộp các khoản của mọi phiếu lương thành số để hạch toán (thiết kế GĐ 4 mục 7.3); thuần Java, đối chiếu với số tính tay ở mục 4 của
 * docs/phases/gd4/data/README.md.
 * <ul>
 *   <li>Tiền khoán vào 622 của lệnh, ở phân xưởng của phiếu báo công đoạn.</li>
 *   <li>Khoản thu nhập khác vào tài khoản của nhóm chi phí ở đơn vị của nhân viên, trừ khi khoản lương khai tài khoản riêng.</li>
 *   <li>Phần doanh nghiệp đóng vào tài khoản của nhóm chi phí.</li>
 *   <li>Tạm ứng không có ở đây: nó đã nằm bên Nợ 334 từ lúc chi.</li>
 * </ul>
 */
final class PayrollCosts {

    private static final String PIECEWORK_ACCOUNT = "622";

    /** Nghĩa của một dòng chi phí; ba loại {@link #WAGE}, {@link #EMPLOYER_COST}, {@link #OTHER_PAYABLE} mang số hiệu tài khoản. */
    enum Kind {
        /** Thu nhập của người lao động, bên Nợ chi phí. */
        WAGE,
        /** Phần doanh nghiệp đóng, bên Nợ chi phí. */
        EMPLOYER_COST,
        /** Phải nộp BHXH, hai phần, gồm bảo hiểm tai nạn lao động. */
        SOCIAL_INSURANCE,
        HEALTH_INSURANCE,
        UNEMPLOYMENT_INSURANCE,
        UNION_FEE,
        INCOME_TAX,
        /** Khoản khấu trừ hoặc chi phí doanh nghiệp tự khai, theo tài khoản Có của khoản lương. */
        OTHER_PAYABLE
    }

    /** Phiếu lương của một người, phần cần để hạch toán. */
    record Slip(UUID orgUnitId, @Nullable CostGroup costGroup, List<PayslipResult.Line> lines) {}

    /** @param amount khác 0; âm khi phiếu báo công đoạn bị đảo hoặc truy thu lớn hơn thu nhập */
    record CostLine(
            Kind kind,
            @Nullable String accountCode,
            @Nullable UUID orgUnitId,
            @Nullable UUID productionOrderId,
            BigDecimal amount) {}

    private record Key(
            Kind kind,
            @Nullable String accountCode,
            @Nullable UUID orgUnitId,
            @Nullable UUID productionOrderId) {}

    private static final Comparator<CostLine> ORDER = Comparator.comparing(CostLine::kind)
            .thenComparing(CostLine::accountCode, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(CostLine::orgUnitId, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(CostLine::productionOrderId, Comparator.nullsFirst(Comparator.naturalOrder()));

    private final Map<Key, BigDecimal> amounts = new LinkedHashMap<>();

    private PayrollCosts() {}

    /** Người chưa chọn nhóm chi phí bị bỏ qua: bảng lương đó đã có lỗi chặn trình. */
    static List<CostLine> of(List<Slip> slips) {
        PayrollCosts costs = new PayrollCosts();
        slips.forEach(costs::add);
        List<CostLine> lines = new ArrayList<>();
        costs.amounts.forEach((key, amount) -> {
            if (amount.signum() != 0) {
                lines.add(
                        new CostLine(key.kind(), key.accountCode(), key.orgUnitId(), key.productionOrderId(), amount));
            }
        });
        lines.sort(ORDER);
        return List.copyOf(lines);
    }

    private void add(Slip slip) {
        CostGroup group = slip.costGroup();
        if (group == null) {
            return;
        }
        String groupAccount = accountOf(group);
        for (PayslipResult.Line line : slip.lines()) {
            if (SystemPayComponent.PIECEWORK.name().equals(line.code())) {
                add(Kind.WAGE, PIECEWORK_ACCOUNT, line.orgUnitId(), line.productionOrderId(), line.amount());
            } else if (line.kind() == PayComponentKind.EARNING) {
                String own = line.accountCode();
                add(Kind.WAGE, own == null ? groupAccount : own, slip.orgUnitId(), null, line.amount());
            } else if (!SystemPayComponent.ADVANCE.name().equals(line.code())) {
                if (line.kind() == PayComponentKind.EMPLOYER_COST) {
                    add(Kind.EMPLOYER_COST, groupAccount, slip.orgUnitId(), null, line.amount());
                }
                Kind payable = payable(line.code());
                add(
                        payable,
                        payable == Kind.OTHER_PAYABLE ? Objects.requireNonNull(line.accountCode()) : null,
                        null,
                        null,
                        line.amount());
            }
        }
    }

    private void add(
            Kind kind,
            @Nullable String accountCode,
            @Nullable UUID orgUnitId,
            @Nullable UUID productionOrderId,
            BigDecimal amount) {
        amounts.merge(new Key(kind, accountCode, orgUnitId, productionOrderId), amount, BigDecimal::add);
    }

    private static String accountOf(CostGroup group) {
        return switch (group) {
            case DIRECT_LABOR -> "622";
            case WORKSHOP -> "6271";
            case SALES -> "6411";
            case ADMIN -> "6421";
        };
    }

    private static Kind payable(String code) {
        return switch (code) {
            case "SI_EMPLOYEE", "SI_PENSION_EMPLOYER", "SI_SICKNESS_EMPLOYER", "SI_ACCIDENT_EMPLOYER" ->
                Kind.SOCIAL_INSURANCE;
            case "HI_EMPLOYEE", "HI_EMPLOYER" -> Kind.HEALTH_INSURANCE;
            case "UI_EMPLOYEE", "UI_EMPLOYER" -> Kind.UNEMPLOYMENT_INSURANCE;
            case "UNION_FEE" -> Kind.UNION_FEE;
            case "INCOME_TAX" -> Kind.INCOME_TAX;
            default -> Kind.OTHER_PAYABLE;
        };
    }
}
