package vn.mep.manufacturing.internal.order;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.manufacturing.ManufacturingApi;
import vn.mep.manufacturing.ProductionActivity;
import vn.mep.manufacturing.ProductionOrderInfo;
import vn.mep.manufacturing.internal.workcenter.CenterCalendars;
import vn.mep.platform.kernel.Amounts;

/** Cài đặt {@link ManufacturingApi}; không kiểm quyền, người gọi đã kiểm quyền của mình. */
@Service
class DefaultManufacturingApi implements ManufacturingApi {

    private static final String ORDER_COLUMNS =
            "o.id, o.doc_no, o.doc_date, o.org_unit_id, o.item_id, o.quantity, o.routing_id is not null as routed, o.closed_on";

    /** Lệnh thuộc phạm vi của {@link #activity}. */
    private static final String IN_SCOPE = """
            o.status = 'APPROVED' and (o.closed_on is null or o.closed_on >= :from)
                and (o.doc_date <= :to or exists (
                    select 1 from mfg.order_stock_line s where s.production_order_id = o.id and s.moved_on <= :to))
            """;

    private static final BigDecimal MINUTES_PER_HOUR = BigDecimal.valueOf(60);

    private final JdbcClient jdbc;
    private final CenterCalendars calendars;

    DefaultManufacturingApi(JdbcClient jdbc, CenterCalendars calendars) {
        this.jdbc = jdbc;
        this.calendars = calendars;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<BigDecimal> workingHours(UUID workCenterId, LocalDateTime from, LocalDateTime to) {
        return calendars
                .of(workCenterId, from.toLocalDate().minusDays(1), to.toLocalDate())
                .map(calendar -> Amounts.divide(
                        BigDecimal.valueOf(calendar.openMinutes(from, to)), MINUTES_PER_HOUR, Amounts.QUANTITY_SCALE));
    }

    /** Giờ và tiền khoán trong tháng. */
    private record Effort(BigDecimal machineHours, BigDecimal laborHours, BigDecimal piecework) {

        private static final Effort NONE = new Effort(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
    }

    private record Receipts(
            BigDecimal inMonth,
            BigDecimal toDate,
            BigDecimal rejectedToDate,
            BigDecimal amountInMonth,
            BigDecimal scrapInMonth) {

        private static final Receipts NONE =
                new Receipts(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean orderExists(UUID productionOrderId) {
        return Boolean.TRUE.equals(
                jdbc.sql("select exists (select 1 from mfg.production_order where id = :id and status = 'APPROVED')")
                        .param("id", productionOrderId)
                        .query(Boolean.class)
                        .single());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<ProductionOrderInfo> orders(Set<UUID> productionOrderIds) {
        if (productionOrderIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("select " + ORDER_COLUMNS
                        + " from mfg.production_order o where o.id in (:ids) and o.status = 'APPROVED' order by o.id")
                .param("ids", productionOrderIds)
                .query((rs, row) -> info(rs))
                .list();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<UUID> orderIdByOpeningRef(String openingRef) {
        return jdbc.sql(
                        "select id from mfg.production_order where lower(opening_ref) = lower(:ref) and status = 'APPROVED'")
                .param("ref", openingRef)
                .query(UUID.class)
                .optional();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<OrderOperation> operation(UUID operationId) {
        return jdbc.sql("select p.id as operation_id, p.op_no, p.name as operation_name, " + ORDER_COLUMNS
                        + " from mfg.production_order_operation p join mfg.production_order o on o.id = p.production_order_id"
                        + " where p.id = :id and o.status = 'APPROVED'")
                .param("id", operationId)
                .query((rs, row) -> new OrderOperation(
                        rs.getObject("operation_id", UUID.class),
                        rs.getInt("op_no"),
                        rs.getString("operation_name"),
                        info(rs)))
                .optional();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<ProductionActivity> activity(YearMonth month) {
        LocalDate from = month.atDay(1);
        LocalDate to = month.atEndOfMonth();
        Map<UUID, Effort> efforts = efforts(from, to);
        Map<UUID, List<ProductionActivity.Operation>> operations = operations(from, to);
        Map<UUID, Receipts> receipts = receipts(from, to);
        return jdbc
                .sql("select " + ORDER_COLUMNS + " from mfg.production_order o where " + IN_SCOPE + " order by o.id")
                .param("from", from)
                .param("to", to)
                .query((rs, row) -> info(rs))
                .list()
                .stream()
                .map(order -> {
                    Effort effort = efforts.getOrDefault(order.id(), Effort.NONE);
                    Receipts received = receipts.getOrDefault(order.id(), Receipts.NONE);
                    LocalDate closedOn = order.closedOn();
                    return new ProductionActivity(
                            order,
                            closedOn != null && !closedOn.isAfter(to),
                            effort.machineHours(),
                            effort.laborHours(),
                            effort.piecework(),
                            List.copyOf(operations.getOrDefault(order.id(), List.of())),
                            received.inMonth(),
                            received.toDate(),
                            received.rejectedToDate(),
                            received.amountInMonth(),
                            received.scrapInMonth());
                })
                .toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<WorkCenterInfo> workCenter(UUID workCenterId) {
        return jdbc.sql(
                        "select id, code, name, org_unit_id, status = 'ACTIVE' as active from mfg.work_center where id = :id")
                .param("id", workCenterId)
                .query((rs, row) -> new WorkCenterInfo(
                        rs.getObject("id", UUID.class),
                        rs.getString("code"),
                        rs.getString("name"),
                        rs.getObject("org_unit_id", UUID.class),
                        rs.getBoolean("active")))
                .optional();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<UUID> workCenterIdByCode(String code) {
        return jdbc.sql("select id from mfg.work_center where lower(code) = lower(:code)")
                .param("code", code)
                .query(UUID.class)
                .optional();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal machineHours(UUID workCenterId, LocalDate after) {
        return jdbc.sql("""
                        select coalesce(sum(case when r.reversal_of_id is null then l.machine_hours else -l.machine_hours end), 0)
                        from mfg.operation_report r
                        join mfg.operation_report_line l on l.operation_report_id = r.id
                        join mfg.production_order_operation op on op.id = l.production_order_operation_id
                        where r.status = 'POSTED' and r.doc_date > :after and op.work_center_id = :center
                        """)
                .param("after", after)
                .param("center", workCenterId)
                .query(BigDecimal.class)
                .single();
    }

    private Map<UUID, Effort> efforts(LocalDate from, LocalDate to) {
        Map<UUID, Effort> efforts = new HashMap<>();
        jdbc.sql("""
                        select l.production_order_id,
                            sum(case when r.reversal_of_id is null then l.machine_hours else -l.machine_hours end) as machine,
                            sum(case when r.reversal_of_id is null then l.labor_hours else -l.labor_hours end) as labor,
                            sum(case when r.reversal_of_id is null then l.piece_amount else -l.piece_amount end) as piecework
                        from mfg.operation_report_line l
                        join mfg.operation_report r on r.id = l.operation_report_id
                        where r.status = 'POSTED' and r.doc_date between :from and :to
                        group by l.production_order_id
                        """).param("from", from).param("to", to).query(rs -> {
            efforts.put(
                    rs.getObject("production_order_id", UUID.class),
                    new Effort(rs.getBigDecimal("machine"), rs.getBigDecimal("labor"), rs.getBigDecimal("piecework")));
        });
        return efforts;
    }

    /** Số đạt, số hỏng cộng từ phiếu báo tới {@code to}, không lấy số đếm trên công đoạn vì số đó gồm cả phiếu của tháng sau. */
    private Map<UUID, List<ProductionActivity.Operation>> operations(LocalDate from, LocalDate to) {
        Map<UUID, List<ProductionActivity.Operation>> operations = new HashMap<>();
        jdbc.sql("""
                        select op.production_order_id, op.id, op.op_no, op.labor_hours, coalesce(d.good, 0) as good,
                            coalesce(d.rejected, 0) as rejected
                        from mfg.production_order_operation op
                        join mfg.production_order o on o.id = op.production_order_id
                        left join (
                            select l.production_order_operation_id as operation_id,
                                sum(case when r.reversal_of_id is null then l.good_quantity else -l.good_quantity end) as good,
                                sum(case when r.reversal_of_id is null then l.rejected_quantity else -l.rejected_quantity end) as rejected
                            from mfg.operation_report_line l
                            join mfg.operation_report r on r.id = l.operation_report_id
                            where r.status = 'POSTED' and r.doc_date <= :to
                            group by l.production_order_operation_id) d on d.operation_id = op.id
                        where\s""" + IN_SCOPE + " order by op.production_order_id, op.op_no")
                .param("from", from)
                .param("to", to)
                .query(rs -> {
                    operations
                            .computeIfAbsent(
                                    rs.getObject("production_order_id", UUID.class), order -> new ArrayList<>())
                            .add(new ProductionActivity.Operation(
                                    rs.getObject("id", UUID.class),
                                    rs.getInt("op_no"),
                                    rs.getBigDecimal("labor_hours"),
                                    rs.getBigDecimal("good"),
                                    rs.getBigDecimal("rejected")));
                });
        return operations;
    }

    private Map<UUID, Receipts> receipts(LocalDate from, LocalDate to) {
        Map<UUID, Receipts> receipts = new HashMap<>();
        jdbc.sql("""
                        select production_order_id,
                            coalesce(sum(base_quantity) filter (where product and moved_on between :from and :to), 0)
                                - coalesce(sum(base_quantity) filter (where product and reversed_on between :from and :to), 0)
                                as in_month,
                            coalesce(sum(base_quantity) filter (where product and moved_on <= :to), 0)
                                - coalesce(sum(base_quantity) filter (where product and reversed_on <= :to), 0) as to_date,
                            coalesce(sum(rejected_base_quantity) filter (where product and moved_on <= :to), 0)
                                - coalesce(sum(rejected_base_quantity) filter (where product and reversed_on <= :to), 0)
                                as rejected_to_date,
                            coalesce(sum(amount) filter (where product and moved_on between :from and :to), 0)
                                - coalesce(sum(amount) filter (where product and reversed_on between :from and :to), 0)
                                as amount_in_month,
                            coalesce(sum(amount) filter (where not product and moved_on between :from and :to), 0)
                                - coalesce(sum(amount) filter (where not product and reversed_on between :from and :to), 0)
                                as scrap_in_month
                        from (
                            select s.*, s.move_type = 'PRODUCTION_RECEIPT' as product
                            from mfg.order_stock_line s
                            where s.move_type in ('PRODUCTION_RECEIPT', 'PRODUCTION_SCRAP') and s.moved_on <= :to) l
                        group by production_order_id
                        """).param("from", from).param("to", to).query(rs -> {
            receipts.put(
                    rs.getObject("production_order_id", UUID.class),
                    new Receipts(
                            rs.getBigDecimal("in_month"),
                            rs.getBigDecimal("to_date"),
                            rs.getBigDecimal("rejected_to_date"),
                            rs.getBigDecimal("amount_in_month"),
                            rs.getBigDecimal("scrap_in_month")));
        });
        return receipts;
    }

    private static ProductionOrderInfo info(ResultSet rs) throws SQLException {
        return new ProductionOrderInfo(
                rs.getObject("id", UUID.class),
                rs.getString("doc_no"),
                rs.getObject("doc_date", LocalDate.class),
                rs.getObject("org_unit_id", UUID.class),
                rs.getObject("item_id", UUID.class),
                rs.getBigDecimal("quantity"),
                rs.getBoolean("routed"),
                rs.getObject("closed_on", LocalDate.class));
    }
}
