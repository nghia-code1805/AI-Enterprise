package vn.mep.hr.internal.contract;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.internal.StaffDirectory;
import vn.mep.hr.internal.StaffDirectory.Staff;

/** Điều khoản hợp đồng của mọi nhân viên trong một tháng, cho bảng lương. Không kiểm quyền. */
@Component
public class ContractTimeline {

    private final ContractRepository contracts;
    private final StaffDirectory staff;

    ContractTimeline(ContractRepository contracts, StaffDirectory staff) {
        this.contracts = contracts;
        this.staff = staff;
    }

    /**
     * Một bản hợp đồng hiệu lực trong khoảng {@code [from, to]} của tháng.
     *
     * @param orgUnitId pháp nhân ký
     */
    public record Segment(
            UUID contractId,
            UUID orgUnitId,
            LocalDate from,
            LocalDate to,
            Contract.Terms terms,
            List<ContractComponent.Allowance> allowances) {}

    /** Các đoạn của tháng theo nhân viên, mỗi người xếp theo ngày và không chồng nhau; ai không có ngày nào thì không có trong kết quả. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, List<Segment>> inMonth(YearMonth month) {
        Map<UUID, List<Contract>> byEmployee = new LinkedHashMap<>();
        contracts
                .approvedUpTo(month.atEndOfMonth())
                .forEach(contract -> byEmployee
                        .computeIfAbsent(contract.getEmployeeId(), id -> new ArrayList<>())
                        .add(contract));
        Map<UUID, Staff> people = staff.of(byEmployee.keySet());
        Map<UUID, List<Segment>> result = new LinkedHashMap<>();
        byEmployee.forEach((employeeId, sequence) -> {
            Staff person = people.get(employeeId);
            List<Segment> segments = segments(sequence, person == null ? null : person.leaveDate(), month);
            if (!segments.isEmpty()) {
                result.put(employeeId, segments);
            }
        });
        return result;
    }

    /** Bản sau thay bản trước từ ngày hiệu lực của nó, kể cả khi bản trước chưa hết hạn. */
    private static List<Segment> segments(List<Contract> sequence, @Nullable LocalDate leaveDate, YearMonth month) {
        List<Segment> segments = new ArrayList<>();
        for (int i = 0; i < sequence.size(); i++) {
            Contract contract = sequence.get(i);
            Contract.Terms terms = contract.terms();
            LocalDate from = later(terms.effectiveFrom(), month.atDay(1));
            LocalDate to = earlier(month.atEndOfMonth(), earlier(terms.endDate(), leaveDate));
            if (i + 1 < sequence.size()) {
                to = earlier(to, sequence.get(i + 1).terms().effectiveFrom().minusDays(1));
            }
            if (to != null && !to.isBefore(from)) {
                segments.add(new Segment(
                        contract.requireId(), contract.getOrgUnitId(), from, to, terms, contract.allowances()));
            }
        }
        return segments;
    }

    private static LocalDate later(LocalDate a, LocalDate b) {
        return a.isBefore(b) ? b : a;
    }

    /** Ngày sớm hơn; trống là không giới hạn. */
    private static @Nullable LocalDate earlier(@Nullable LocalDate a, @Nullable LocalDate b) {
        if (a == null || b == null) {
            return a == null ? b : a;
        }
        return a.isBefore(b) ? a : b;
    }
}
