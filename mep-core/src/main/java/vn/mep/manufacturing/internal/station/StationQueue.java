package vn.mep.manufacturing.internal.station;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.EmployeeInfo;
import vn.mep.hr.HrApi;
import vn.mep.manufacturing.internal.order.OperationOutput;
import vn.mep.manufacturing.internal.order.RemainingWork;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;

/** Việc đang chờ của một trung tâm công việc, đã trừ số bấm ở trạm mà phiếu báo chưa duyệt. Chỉ đọc, không kiểm quyền. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class StationQueue {

    private final JdbcClient jdbc;
    private final OperationOutput output;
    private final MasterDataApi masterData;
    private final HrApi hr;

    StationQueue(JdbcClient jdbc, OperationOutput output, MasterDataApi masterData, HrApi hr) {
        this.jdbc = jdbc;
        this.output = output;
        this.masterData = masterData;
        this.hr = hr;
    }

    /** Người đang làm một công đoạn. */
    public record Worker(String employeeCode, String fullName, Instant since) {}

    /**
     * Một công đoạn trên danh sách của trạm. Không có tiền khoán: màn hình ở chỗ nhiều người đi qua.
     *
     * @param remaining   số còn phải làm; 0 khi chỉ còn người đang làm dở
     * @param scheduledAt giờ bắt đầu theo lịch xưởng gần nhất; trống khi chưa xếp lịch
     */
    public record QueuedOperation(
            UUID orderId,
            String orderNo,
            LocalDate dueDate,
            UUID itemId,
            String itemCode,
            String itemName,
            UUID operationId,
            int opNo,
            String operationName,
            BigDecimal remaining,
            @Nullable Instant scheduledAt,
            @Nullable Instant scheduledEndAt,
            @Nullable UUID equipmentId,
            @Nullable String equipmentCode,
            List<Worker> workers) {}

    private record Row(
            UUID orderId,
            String orderNo,
            LocalDate dueDate,
            UUID itemId,
            BigDecimal quantity,
            UUID operationId,
            int opNo,
            String name,
            UUID centerId,
            RemainingWork.Done done,
            @Nullable Instant startAt,
            @Nullable Instant endAt,
            @Nullable UUID equipmentId,
            @Nullable String equipmentCode) {}

    private record Working(UUID operationId, UUID employeeId, Instant since) {}

    List<QueuedOperation> of(UUID centerId) {
        Map<UUID, List<Row>> orders = rows(centerId).stream()
                .collect(Collectors.groupingBy(Row::orderId, LinkedHashMap::new, Collectors.toList()));
        Map<UUID, List<Worker>> workers = workers(centerId);
        Map<UUID, ItemInfo> items = masterData.items(
                orders.values().stream().map(rows -> rows.getFirst().itemId()).collect(Collectors.toSet()));
        List<QueuedOperation> queue = new ArrayList<>();
        orders.values().forEach(rows -> {
            List<BigDecimal> remaining = RemainingWork.of(
                    rows.getFirst().quantity(), rows.stream().map(Row::done).toList());
            for (int i = 0; i < rows.size(); i++) {
                Row row = rows.get(i);
                List<Worker> working = workers.getOrDefault(row.operationId(), List.of());
                if (row.centerId().equals(centerId) && (remaining.get(i).signum() > 0 || !working.isEmpty())) {
                    queue.add(operation(row, remaining.get(i), items.get(row.itemId()), working));
                }
            }
        });
        queue.sort(Comparator.comparing(
                        QueuedOperation::scheduledAt, Comparator.nullsLast(Comparator.<Instant>naturalOrder()))
                .thenComparing(QueuedOperation::dueDate)
                .thenComparing(QueuedOperation::orderNo)
                .thenComparing(QueuedOperation::opNo));
        return List.copyOf(queue);
    }

    /** Lệnh của công đoạn làm ở trung tâm này; rỗng khi không có. */
    Optional<UUID> orderOf(UUID operationId, UUID centerId) {
        return jdbc.sql("""
                        select production_order_id from mfg.production_order_operation
                        where id = :id and work_center_id = :center
                        """)
                .param("id", operationId)
                .param("center", centerId)
                .query(UUID.class)
                .optional();
    }

    /** Lý do phiếu báo sẽ bị chặn ở công đoạn này nếu gom hết số đã bấm của lệnh; trống là không có gì. */
    List<String> warnings(UUID operationId) {
        UUID orderId = jdbc.sql("select production_order_id from mfg.production_order_operation where id = :id")
                .param("id", operationId)
                .query(UUID.class)
                .single();
        List<OperationOutput.Delta> pending = jdbc.sql("""
                        select op.id, sum(e.good_quantity) as good, sum(e.rejected_quantity) as rejected
                        from mfg.station_entry e
                            join mfg.production_order_operation op on op.id = e.production_order_operation_id
                        where op.production_order_id = :order and e.finished_at is not null group by op.id
                        """)
                .param("order", orderId)
                .query((rs, row) -> new OperationOutput.Delta(
                        rs.getObject("id", UUID.class), rs.getBigDecimal("good"), rs.getBigDecimal("rejected")))
                .list();
        return output.problems(Set.of(orderId), pending).stream()
                .filter(problem -> problem.operationId().equals(operationId))
                .map(OperationOutput.Problem::message)
                .toList();
    }

    private static QueuedOperation operation(
            Row row, BigDecimal remaining, @Nullable ItemInfo item, Collection<Worker> workers) {
        return new QueuedOperation(
                row.orderId(),
                row.orderNo(),
                row.dueDate(),
                row.itemId(),
                item == null ? "" : item.code(),
                item == null ? "" : item.name(),
                row.operationId(),
                row.opNo(),
                row.name(),
                remaining,
                row.startAt(),
                row.endAt(),
                row.equipmentId(),
                row.equipmentCode(),
                List.copyOf(workers));
    }

    /** Mọi công đoạn của các lệnh đang mở có đi qua trung tâm: số còn lại của một công đoạn phụ thuộc công đoạn trước ở nơi khác. */
    private List<Row> rows(UUID centerId) {
        return jdbc.sql("""
                        select o.id as order_id, o.doc_no, o.due_date, o.item_id, o.quantity, op.id, op.op_no, op.name, op.work_center_id,
                            op.good_quantity + coalesce(e.good, 0) as good, op.rejected_quantity + coalesce(e.rejected, 0) as rejected,
                            s.start_at, s.end_at, s.equipment_id, s.equipment_code
                        from mfg.production_order o
                            join mfg.production_order_operation op on op.production_order_id = o.id
                            left join mfg.schedule_operation s on s.production_order_operation_id = op.id
                            left join lateral (
                                select sum(good_quantity) as good, sum(rejected_quantity) as rejected from mfg.station_entry
                                where production_order_operation_id = op.id and finished_at is not null) e on true
                        where o.status = 'APPROVED' and o.closed_on is null
                            and exists (select 1 from mfg.production_order_operation here
                                where here.production_order_id = o.id and here.work_center_id = :center)
                        order by o.id, op.op_no
                        """)
                .param("center", centerId)
                .query((rs, n) -> new Row(
                        rs.getObject("order_id", UUID.class),
                        rs.getString("doc_no"),
                        rs.getObject("due_date", LocalDate.class),
                        rs.getObject("item_id", UUID.class),
                        rs.getBigDecimal("quantity"),
                        rs.getObject("id", UUID.class),
                        rs.getInt("op_no"),
                        rs.getString("name"),
                        rs.getObject("work_center_id", UUID.class),
                        new RemainingWork.Done(rs.getBigDecimal("good"), rs.getBigDecimal("rejected")),
                        instant(rs.getTimestamp("start_at")),
                        instant(rs.getTimestamp("end_at")),
                        rs.getObject("equipment_id", UUID.class),
                        rs.getString("equipment_code")))
                .list();
    }

    private Map<UUID, List<Worker>> workers(UUID centerId) {
        List<Working> rows = jdbc.sql("""
                        select production_order_operation_id, employee_id, started_at from mfg.station_entry
                        where work_center_id = :center and finished_at is null order by started_at, id
                        """)
                .param("center", centerId)
                .query((rs, n) -> new Working(
                        rs.getObject("production_order_operation_id", UUID.class),
                        rs.getObject("employee_id", UUID.class),
                        rs.getTimestamp("started_at").toInstant()))
                .list();
        Map<UUID, EmployeeInfo> people =
                hr.employees(rows.stream().map(Working::employeeId).collect(Collectors.toSet()));
        return rows.stream()
                .collect(Collectors.groupingBy(
                        Working::operationId,
                        Collectors.mapping(
                                row -> worker(people.get(row.employeeId()), row.since()), Collectors.toList())));
    }

    private static Worker worker(@Nullable EmployeeInfo employee, Instant since) {
        return new Worker(employee == null ? "" : employee.code(), employee == null ? "" : employee.fullName(), since);
    }

    private static @Nullable Instant instant(@Nullable Timestamp value) {
        return value == null ? null : value.toInstant();
    }
}
