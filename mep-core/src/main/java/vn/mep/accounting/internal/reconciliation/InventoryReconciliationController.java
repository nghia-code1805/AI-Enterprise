package vn.mep.accounting.internal.reconciliation;

import java.time.LocalDate;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Đối chiếu tồn kho với sổ cái ({@code /api/inventory-reconciliation}, thiết kế GĐ 2 mục 8). Quyền kiểm ở service. */
@RestController
@Profile("api")
@RequestMapping("/api/inventory-reconciliation")
public class InventoryReconciliationController {

    private final InventoryReconciliationService service;

    InventoryReconciliationController(InventoryReconciliationService service) {
        this.service = service;
    }

    /** So giá trị tồn và số dư sổ cái ở cuối ngày {@code date}. */
    @GetMapping
    public InventoryReconciliation get(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return service.at(date);
    }
}
