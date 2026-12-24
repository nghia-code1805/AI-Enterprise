package vn.mep.hr.internal.contract;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.internal.StaffDirectory;
import vn.mep.hr.internal.calendar.WageRegionCode;
import vn.mep.hr.internal.calendar.WorkCalendars;
import vn.mep.platform.PlatformApi;

/** So lương hợp đồng lao động với lương tối thiểu vùng ở ngày hiệu lực; chỉ cảnh báo (thiết kế GĐ 4 mục 3). */
@Component
class MinimumWage {

    private final StaffDirectory staff;
    private final WorkCalendars calendars;
    private final PlatformApi platform;

    MinimumWage(StaffDirectory staff, WorkCalendars calendars, PlatformApi platform) {
        this.staff = staff;
        this.calendars = calendars;
        this.platform = platform;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    List<String> warnings(Contract contract) {
        Contract.Terms terms = contract.terms();
        if (terms.contractType() == ContractType.SERVICE) {
            return List.of();
        }
        UUID employeeId = contract.getEmployeeId();
        StaffDirectory.Staff employee = staff.of(List.of(employeeId)).get(employeeId);
        UUID unit = employee == null ? contract.getOrgUnitId() : employee.orgUnitId();
        WageRegionCode region = calendars.regionOf(unit, terms.effectiveFrom()).orElse(null);
        if (region == null) {
            return List.of("Chưa khai vùng lương của đơn vị nhân viên nên chưa so được với lương tối thiểu vùng.");
        }
        BigDecimal minimum = platform.legalParam("min_wage.monthly", region.name(), terms.effectiveFrom())
                .value();
        return terms.wage().compareTo(minimum) >= 0
                ? List.of()
                : List.of("Lương thấp hơn lương tối thiểu vùng " + region + " ("
                        + minimum.stripTrailingZeros().toPlainString() + " đồng một tháng).");
    }
}
