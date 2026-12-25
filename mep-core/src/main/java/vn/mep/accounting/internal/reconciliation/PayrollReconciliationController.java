package vn.mep.accounting.internal.reconciliation;

import java.time.LocalDate;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Đối chiếu lương, bảo hiểm, thuế với sổ cái ({@code /api/payroll-reconciliation}, thiết kế GĐ 4 mục 8). Quyền kiểm ở service. */
@RestController
@Profile("api")
@RequestMapping("/api/payroll-reconciliation")
public class PayrollReconciliationController {

    private final PayrollReconciliationService service;

    PayrollReconciliationController(PayrollReconciliationService service) {
        this.service = service;
    }

    /** So số phải trả và số dư sổ cái ở cuối ngày {@code date}. */
    @GetMapping
    public PayrollReconciliation get(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return service.at(date);
    }
}
