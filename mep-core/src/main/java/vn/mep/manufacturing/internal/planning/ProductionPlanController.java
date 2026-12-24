package vn.mep.manufacturing.internal.planning;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Gợi ý kế hoạch sản xuất ({@code /api/production-plan}); quyền kiểm ở {@link PlanLineService}. */
@RestController
@Profile("api")
@RequestMapping("/api/production-plan")
public class ProductionPlanController {

    private final PlanLineService service;

    ProductionPlanController(PlanLineService service) {
        this.service = service;
    }

    /** Gợi ý theo tháng của mọi mặt hàng có dự báo, đơn bán chưa giao hoặc kế hoạch, từ tháng của {@code from} tới tháng của {@code to}. */
    @GetMapping("/suggestions")
    public List<PlanSuggestionView> suggestions(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.suggestions(from, to).stream()
                .map(line -> new PlanSuggestionView(
                        line.itemId(),
                        line.month(),
                        line.forecast(),
                        line.openOrders(),
                        line.suggested(),
                        line.planned()))
                .toList();
    }

    /** {@code suggested} là số lớn hơn giữa dự báo và đơn bán chưa giao; {@code planned} là số đã có trên kế hoạch của tháng. */
    public record PlanSuggestionView(
            UUID itemId,
            LocalDate month,
            BigDecimal forecast,
            BigDecimal openOrders,
            BigDecimal suggested,
            BigDecimal planned) {}
}
