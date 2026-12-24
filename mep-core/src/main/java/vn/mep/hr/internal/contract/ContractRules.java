package vn.mep.hr.internal.contract;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.FieldViolation;

/** Luật của điều khoản hợp đồng và của dãy hợp đồng một nhân viên; thuần Java, không đọc database. */
final class ContractRules {

    /**
     * Hợp đồng lao động ngắn hơn số tháng này thì khấu trừ thuế theo tỷ lệ cố định (NĐ 253/2026/NĐ-CP, Điều 50 khoản 2): ranh giới phân
     * loại hợp đồng, không phải mức tiền hay tỷ lệ nên không nằm ở tham số pháp lý.
     */
    private static final int SHORT_TERM_MONTHS = 3;

    private ContractRules() {}

    /** @param startedOn ngày bắt đầu của hợp đồng gốc: thời hạn tính cả phần trước phụ lục */
    static List<FieldViolation> ofTerms(Contract.Terms terms, LocalDate startedOn) {
        List<FieldViolation> violations = new ArrayList<>();
        LocalDate end = terms.endDate();
        switch (terms.contractType()) {
            case INDEFINITE -> {
                if (end != null) {
                    violations.add(new FieldViolation(
                            "endDate", "Hợp đồng không xác định thời hạn thì không có ngày kết thúc."));
                }
            }
            case FIXED_TERM, PROBATION -> {
                if (end == null) {
                    violations.add(new FieldViolation("endDate", "Loại hợp đồng này phải có ngày kết thúc."));
                }
            }
            case SERVICE -> {}
        }
        if (end != null && end.isBefore(terms.effectiveFrom())) {
            violations.add(new FieldViolation("endDate", "Ngày kết thúc không được trước ngày hiệu lực."));
        }
        boolean flat = terms.taxMethod() == TaxMethod.FLAT || terms.taxMethod() == TaxMethod.FLAT_COMMITTED;
        if (flat && terms.contractType() != ContractType.SERVICE && !shortTerm(startedOn, end)) {
            violations.add(
                    new FieldViolation(
                            "taxMethod",
                            "Chỉ hợp đồng dưới 3 tháng hoặc không phải hợp đồng lao động mới khấu trừ thuế theo tỷ lệ cố định."));
        }
        return violations;
    }

    private static boolean shortTerm(LocalDate startedOn, @Nullable LocalDate end) {
        return end != null
                && end.isBefore(startedOn.plusMonths(SHORT_TERM_MONTHS).minusDays(1));
    }

    /**
     * {@code next} đặt được vào dãy bản đã duyệt {@code approved} của cùng nhân viên: không trùng ngày hiệu lực; mọi phụ lục, kể cả bản đã duyệt
     * phía sau, phải nối vào đúng hợp đồng đang hiệu lực ở ngày của nó; trong một tháng chỉ có một pháp nhân (TK-3).
     */
    static List<FieldViolation> ofTimeline(Contract next, List<Contract> approved) {
        List<FieldViolation> violations = new ArrayList<>();
        if (approved.stream().anyMatch(c -> c.getEffectiveFrom().equals(next.getEffectiveFrom()))) {
            violations.add(new FieldViolation(
                    "effectiveFrom", "Nhân viên đã có hợp đồng hoặc phụ lục được duyệt hiệu lực đúng ngày này."));
            return violations;
        }
        List<Contract> timeline = new ArrayList<>(approved);
        timeline.add(next);
        timeline.sort(Comparator.comparing(Contract::getEffectiveFrom));
        // Xét cả dãy, không chỉ bản đang trình: chèn một bản vào giữa có thể làm phụ lục đã duyệt phía sau nối nhầm hợp
        // đồng.
        for (int i = 0; i < timeline.size(); i++) {
            Contract amendment = timeline.get(i);
            if (amendment.getKind() == ContractKind.AMENDMENT
                    && !(i > 0 && continues(timeline.get(i - 1), amendment))) {
                violations.add(
                        amendment == next
                                ? new FieldViolation(
                                        "baseContractId",
                                        "Hợp đồng gốc không còn hiệu lực ở ngày hiệu lực của phụ lục.")
                                : new FieldViolation(
                                        "effectiveFrom",
                                        "Phụ lục đã duyệt hiệu lực từ " + amendment.getEffectiveFrom()
                                                + " sẽ không còn nối liền hợp đồng gốc của nó."));
            }
        }
        for (int i = 1; i < timeline.size(); i++) {
            Contract before = timeline.get(i - 1);
            Contract after = timeline.get(i);
            LocalDate monthStart = YearMonth.from(after.getEffectiveFrom()).atDay(1);
            boolean sameMonth = after.getEffectiveFrom().isAfter(monthStart)
                    && (before.getEndDate() == null || !before.getEndDate().isBefore(monthStart));
            if (sameMonth && !before.getOrgUnitId().equals(after.getOrgUnitId())) {
                violations.add(
                        new FieldViolation(
                                "effectiveFrom",
                                "Trong một tháng nhân viên chỉ thuộc một pháp nhân: đổi pháp nhân phải hiệu lực từ ngày đầu tháng."));
                break;
            }
        }
        return violations;
    }

    /** Phụ lục nối vào bản liền trước: cùng hợp đồng gốc và bản đó còn hiệu lực tới ngày liền trước (gia hạn bắt đầu ngay sau ngày cuối). */
    private static boolean continues(Contract before, Contract amendment) {
        return before.covers(amendment.getEffectiveFrom().minusDays(1))
                && before.rootId().equals(amendment.rootId());
    }
}
