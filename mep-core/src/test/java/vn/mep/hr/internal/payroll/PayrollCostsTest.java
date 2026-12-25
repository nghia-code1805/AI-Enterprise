package vn.mep.hr.internal.payroll;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import vn.mep.hr.internal.paycomponent.PayComponentKind;
import vn.mep.hr.internal.paycomponent.SystemPayComponent;
import vn.mep.hr.internal.payroll.PayrollCosts.CostLine;
import vn.mep.hr.internal.payroll.PayrollCosts.Slip;
import vn.mep.hr.internal.personnel.CostGroup;

/** Số mong đợi là hai bút toán HR-PAY, HR-INS tính tay ở mục 4 của docs/phases/gd4/data/README.md. */
class PayrollCostsTest {

    private static final UUID HC = UUID.randomUUID();
    private static final UUID KD = UUID.randomUUID();
    private static final UUID PX1 = UUID.randomUUID();
    private static final UUID PX2 = UUID.randomUUID();
    private static final UUID L1 = UUID.randomUUID();
    private static final UUID L2 = UUID.randomUUID();
    private static final UUID L3 = UUID.randomUUID();

    private static final Map<UUID, String> NAMES =
            Map.of(HC, "HC", KD, "KD", PX1, "PX1", PX2, "PX2", L1, "L1", L2, "L2", L3, "L3");

    private static PayslipResult.Line line(String code, PayComponentKind kind, long amount, @Nullable String account) {
        return new PayslipResult.Line(code, kind, BigDecimal.valueOf(amount), BigDecimal.ZERO, account, null, null);
    }

    private static PayslipResult.Line wage(long amount) {
        return line("TIME_WAGE", PayComponentKind.EARNING, amount, null);
    }

    private static PayslipResult.Line pieces(UUID workshop, UUID order, long amount) {
        return new PayslipResult.Line(
                "PIECEWORK",
                PayComponentKind.EARNING,
                BigDecimal.valueOf(amount),
                BigDecimal.ZERO,
                null,
                workshop,
                order);
    }

    /** Các khoản bảo hiểm và thuế của một người theo lương đóng. */
    private static List<PayslipResult.Line> person(
            long socialBase, long unemploymentBase, long tax, PayslipResult.Line... earnings) {
        List<PayslipResult.Line> lines = new ArrayList<>(List.of(earnings));
        contribute(lines, SystemPayComponent.SI_EMPLOYEE, socialBase * 80 / 1000);
        contribute(lines, SystemPayComponent.HI_EMPLOYEE, socialBase * 15 / 1000);
        contribute(lines, SystemPayComponent.UI_EMPLOYEE, unemploymentBase * 10 / 1000);
        contribute(lines, SystemPayComponent.SI_PENSION_EMPLOYER, socialBase * 140 / 1000);
        contribute(lines, SystemPayComponent.SI_SICKNESS_EMPLOYER, socialBase * 30 / 1000);
        contribute(lines, SystemPayComponent.SI_ACCIDENT_EMPLOYER, socialBase * 5 / 1000);
        contribute(lines, SystemPayComponent.HI_EMPLOYER, socialBase * 30 / 1000);
        contribute(lines, SystemPayComponent.UI_EMPLOYER, unemploymentBase * 10 / 1000);
        contribute(lines, SystemPayComponent.UNION_FEE, socialBase * 20 / 1000);
        contribute(lines, SystemPayComponent.INCOME_TAX, tax);
        return lines;
    }

    private static void contribute(List<PayslipResult.Line> lines, SystemPayComponent component, long amount) {
        if (amount != 0) {
            lines.add(line(component.name(), component.kind(), amount, null));
        }
    }

    private static List<String> costs(Slip... slips) {
        return PayrollCosts.of(List.of(slips)).stream()
                .map(PayrollCostsTest::text)
                .toList();
    }

    private static String text(CostLine line) {
        UUID unit = line.orgUnitId();
        UUID order = line.productionOrderId();
        return line.kind() + " " + line.accountCode() + " " + (unit == null ? "-" : NAMES.get(unit)) + " "
                + (order == null ? "-" : NAMES.get(order)) + " " + line.amount();
    }

    @Test
    void theEightPeopleOfTheSampleCompanyGiveTheTwoHandCalculatedEntries() {
        List<PayslipResult.Line> nv08 = person(20_800_000, 20_800_000, 230_800, wage(28_300_000));
        nv08.add(line("ADVANCE", PayComponentKind.DEDUCTION, 2_000_000, null));
        assertThat(costs(
                        new Slip(HC, CostGroup.ADMIN, person(20_000_000, 20_000_000, 120_000, wage(20_000_000))),
                        new Slip(KD, CostGroup.SALES, person(30_000_000, 30_000_000, 545_000, wage(36_500_000))),
                        new Slip(PX1, CostGroup.WORKSHOP, person(50_600_000, 60_000_000, 2_169_300, wage(60_000_000))),
                        new Slip(PX1, CostGroup.DIRECT_LABOR, person(11_440_000, 11_440_000, 0, wage(14_960_000))),
                        new Slip(
                                PX1,
                                CostGroup.DIRECT_LABOR,
                                person(
                                        7_800_000,
                                        7_800_000,
                                        0,
                                        wage(1_014_286),
                                        pieces(PX1, L1, 5_000_000),
                                        pieces(PX1, L3, 1_000_000),
                                        pieces(PX2, L2, 3_000_000))),
                        new Slip(PX2, CostGroup.DIRECT_LABOR, person(0, 0, 0, pieces(PX2, L2, 5_400_000))),
                        new Slip(HC, CostGroup.ADMIN, person(0, 0, 600_000, wage(6_000_000))),
                        new Slip(PX2, CostGroup.DIRECT_LABOR, nv08)))
                .as("không có dòng tạm ứng")
                .containsExactlyInAnyOrder(
                        "WAGE 622 PX1 L1 5000000",
                        "WAGE 622 PX1 L3 1000000",
                        "WAGE 622 PX2 L2 8400000",
                        "WAGE 622 PX1 - 15974286",
                        "WAGE 622 PX2 - 28300000",
                        "WAGE 6271 PX1 - 60000000",
                        "WAGE 6411 KD - 36500000",
                        "WAGE 6421 HC - 26000000",
                        "EMPLOYER_COST 622 PX1 - 4521400",
                        "EMPLOYER_COST 622 PX2 - 4888000",
                        "EMPLOYER_COST 6271 PX1 - 11985000",
                        "EMPLOYER_COST 6411 KD - 7050000",
                        "EMPLOYER_COST 6421 HC - 4700000",
                        "SOCIAL_INSURANCE null - - 35863200",
                        "HEALTH_INSURANCE null - - 6328800",
                        "UNEMPLOYMENT_INSURANCE null - - 3000800",
                        "UNION_FEE null - - 2812800",
                        "INCOME_TAX null - - 3665100");
    }

    @Test
    void componentsWithTheirOwnAccountAndNegativePiecework() {
        assertThat(costs(new Slip(
                        HC,
                        CostGroup.ADMIN,
                        List.of(
                                wage(10_000_000),
                                line("TRAINING", PayComponentKind.EARNING, 700_000, "6428"),
                                line("LOAN", PayComponentKind.DEDUCTION, 300_000, "1388"),
                                line("PENSION_FUND", PayComponentKind.EMPLOYER_COST, 200_000, "3388"),
                                pieces(PX1, L1, -50_000),
                                pieces(PX1, L3, 40_000),
                                pieces(PX1, L3, -40_000)))))
                .containsExactlyInAnyOrder(
                        "WAGE 6421 HC - 10000000",
                        "WAGE 6428 HC - 700000",
                        "WAGE 622 PX1 L1 -50000",
                        "EMPLOYER_COST 6421 HC - 200000",
                        "OTHER_PAYABLE 1388 - - 300000",
                        "OTHER_PAYABLE 3388 - - 200000");
    }

    @Test
    void someoneWithoutACostGroupIsLeftOut() {
        assertThat(costs(new Slip(HC, null, List.of(wage(1_000_000))))).isEmpty();
    }
}
