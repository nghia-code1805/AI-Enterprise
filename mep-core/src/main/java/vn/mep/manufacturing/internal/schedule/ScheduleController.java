package vn.mep.manufacturing.internal.schedule;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;

/** Lịch xưởng của lần xếp xong gần nhất ({@code /api/schedule}); quyền kiểm ở {@link ScheduleQueries}. */
@RestController
@Profile("api")
@RequestMapping("/api/schedule")
public class ScheduleController {

    private final ScheduleQueries queries;

    ScheduleController(ScheduleQueries queries) {
        this.queries = queries;
    }

    /** Lịch từng chỗ làm, theo giờ bắt đầu; {@code from}, {@code to} lấy công đoạn có phần nằm trong khoảng ngày. */
    @GetMapping("/operations")
    public PageResult<ScheduleQueries.ScheduledOperationView> operations(
            @RequestParam(required = false) @Nullable UUID workCenterId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Nullable LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Nullable LocalDate to,
            PageQuery pageQuery) {
        return PageResult.of(queries.operations(workCenterId, from, to, pageQuery.toPageable()));
    }

    /** Lệnh theo hạn, kèm lúc xong, số ngày trễ và nơi chờ lâu nhất. */
    @GetMapping("/orders")
    public PageResult<ScheduleQueries.ScheduledOrderView> orders(
            @RequestParam(required = false) @Nullable Boolean late, PageQuery pageQuery) {
        return PageResult.of(queries.orders(late, pageQuery.toPageable()));
    }

    /** Tải mỗi trung tâm mỗi ngày, tối đa 62 ngày. */
    @GetMapping("/load")
    public List<ScheduleQueries.ScheduleLoadView> load(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return queries.load(from, to);
    }
}
