package vn.mep.manufacturing.internal.order;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.manufacturing.internal.setting.ProductionSettingService;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;

/**
 * Số đạt, số hỏng theo công đoạn của lệnh, cho phiếu báo công đoạn ({@code internal.shopfloor}, thiết kế GĐ 3 mục 6). Ghi bằng JDBC như
 * {@link OrderCounters}: người gọi khóa các lệnh ({@link #lock}) trước khi {@link #problems} và {@link #apply}. Không kiểm quyền: người gọi đã
 * kiểm quyền của mình.
 */
@Component
public class OperationOutput {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final JdbcClient jdbc;
    private final ProductionSettingService settings;
    private final PlatformApi platform;

    OperationOutput(JdbcClient jdbc, ProductionSettingService settings, PlatformApi platform) {
        this.jdbc = jdbc;
        this.settings = settings;
        this.platform = platform;
    }

    /**
     * Một công đoạn của lệnh như phiếu báo cần biết.
     *
     * @param workshopId phân xưởng của trung tâm công việc làm công đoạn này
     * @param orderNo    số lệnh; trống khi lệnh chưa duyệt
     * @param orderDate  ngày lệnh
     * @param open       lệnh đã duyệt và chưa đóng
     */
    public record Operation(
            UUID id,
            UUID orderId,
            @Nullable String orderNo,
            LocalDate orderDate,
            boolean open,
            UUID workshopId,
            BigDecimal pieceRate) {}

    /** Số cộng vào (dương) hoặc trừ lại (âm, phiếu đảo) của một công đoạn; mỗi công đoạn một phần tử. */
    public record Delta(UUID operationId, BigDecimal good, BigDecimal rejected) {}

    /** Công đoạn không nhận được số của phiếu và lý do. */
    public record Problem(UUID operationId, String message) {}

    private record Step(UUID id, UUID orderId, int opNo, String name, BigDecimal good) {}

    private record Head(BigDecimal quantity, BigDecimal received) {}

    /** Khóa các đầu lệnh {@code FOR UPDATE} theo id tăng dần: hai phiếu cùng duyệt, phiếu kho và lần đóng lệnh xếp hàng ở đây. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(Set<UUID> orderIds) {
        jdbc.sql("select id from mfg.production_order where id in (:ids) order by id for update")
                .param("ids", orderIds)
                .query(UUID.class)
                .list();
    }

    /** Công đoạn theo id, đọc mới; id không có thì không có trong kết quả. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, Operation> operations(Set<UUID> operationIds) {
        if (operationIds.isEmpty()) {
            return Map.of();
        }
        return jdbc
                .sql("""
                        select op.id, o.id as order_id, o.doc_no, o.doc_date, o.status = 'APPROVED' and o.closed_on is null as open,
                            c.org_unit_id, op.piece_rate
                        from mfg.production_order_operation op
                        join mfg.production_order o on o.id = op.production_order_id
                        join mfg.work_center c on c.id = op.work_center_id
                        where op.id in (:ids)
                        """)
                .param("ids", operationIds)
                .query((rs, row) -> new Operation(
                        rs.getObject("id", UUID.class),
                        rs.getObject("order_id", UUID.class),
                        rs.getString("doc_no"),
                        rs.getObject("doc_date", LocalDate.class),
                        rs.getBoolean("open"),
                        rs.getObject("org_unit_id", UUID.class),
                        rs.getBigDecimal("piece_rate")))
                .list()
                .stream()
                .collect(Collectors.toMap(Operation::id, operation -> operation));
    }

    /**
     * Kiểm số đạt lũy kế sau khi áp cả bộ {@code deltas}: công đoạn đầu không vượt số lượng lệnh cộng mức cho phép, công đoạn sau không vượt
     * công đoạn trước, và số đã nhập kho không vượt công đoạn cuối. Số hỏng không tính vào vì sản phẩm hỏng có thể làm lại ngay tại công đoạn.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Problem> problems(Set<UUID> orderIds, Collection<Delta> deltas) {
        Map<UUID, BigDecimal> change = deltas.stream().collect(Collectors.toMap(Delta::operationId, Delta::good));
        Map<UUID, Head> heads = heads(orderIds);
        BigDecimal percent = HUNDRED.add(settings.limits().overProductionPercent());
        Map<UUID, Step> previousOf = new HashMap<>();
        List<Problem> problems = new ArrayList<>();
        List<Step> steps = steps(orderIds);
        for (int i = 0; i < steps.size(); i++) {
            Step before = steps.get(i);
            BigDecimal delta = change.getOrDefault(before.id(), BigDecimal.ZERO);
            Step step = new Step(
                    before.id(),
                    before.orderId(),
                    before.opNo(),
                    before.name(),
                    before.good().add(delta));
            Step previous = previousOf.put(step.orderId(), step);
            Head head = heads.get(step.orderId());
            if (head == null) {
                throw new IllegalStateException("Không có lệnh sản xuất " + step.orderId());
            }
            if (previous != null) {
                if (step.good().compareTo(previous.good()) > 0) {
                    // Báo ở dòng gây ra: công đoạn này tăng, hoặc (phiếu đảo) công đoạn trước giảm.
                    problems.add(new Problem(
                            delta.signum() > 0 ? step.id() : previous.id(),
                            "Số đạt lũy kế của công đoạn " + label(step) + " vượt công đoạn trước " + label(previous)
                                    + "."));
                }
            } else if (delta.signum() > 0) {
                BigDecimal limit = Amounts.divide(head.quantity().multiply(percent), HUNDRED, Amounts.QUANTITY_SCALE);
                if (step.good().compareTo(limit) > 0) {
                    problems.add(new Problem(
                            step.id(),
                            "Số đạt lũy kế của công đoạn " + label(step) + " vượt số lượng lệnh cho phép ("
                                    + plain(limit) + ")."));
                }
            }
            boolean last = i == steps.size() - 1 || !steps.get(i + 1).orderId().equals(step.orderId());
            if (last && head.received().compareTo(step.good()) > 0) {
                problems.add(new Problem(
                        step.id(),
                        "Lệnh đã nhập kho " + plain(head.received()) + ", nhiều hơn số đạt còn lại của công đoạn cuối "
                                + label(step) + "."));
            }
        }
        return List.copyOf(problems);
    }

    /** Cộng (hoặc trừ) số của phiếu vào công đoạn và báo giao diện các lệnh đã đổi. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void apply(Set<UUID> orderIds, Collection<Delta> deltas) {
        for (Delta delta : deltas) {
            int updated = jdbc.sql("""
                            update mfg.production_order_operation set good_quantity = good_quantity + :good,
                                rejected_quantity = rejected_quantity + :rejected where id = :id
                            """)
                    .param("good", delta.good())
                    .param("rejected", delta.rejected())
                    .param("id", delta.operationId())
                    .update();
            if (updated != 1) {
                throw new IllegalStateException("Không có công đoạn " + delta.operationId());
            }
        }
        orderIds.forEach(id -> platform.notifyChange(ProductionOrderService.TOPIC, id));
    }

    private List<Step> steps(Set<UUID> orderIds) {
        return jdbc.sql("""
                        select id, production_order_id, op_no, name, good_quantity
                        from mfg.production_order_operation where production_order_id in (:ids) order by production_order_id, op_no
                        """)
                .param("ids", orderIds)
                .query((rs, row) -> new Step(
                        rs.getObject("id", UUID.class),
                        rs.getObject("production_order_id", UUID.class),
                        rs.getInt("op_no"),
                        rs.getString("name"),
                        rs.getBigDecimal("good_quantity")))
                .list();
    }

    private Map<UUID, Head> heads(Set<UUID> orderIds) {
        Map<UUID, Head> heads = new HashMap<>();
        jdbc.sql("""
                        select id, quantity, received_quantity + rejected_quantity as received
                        from mfg.production_order where id in (:ids)
                        """).param("ids", orderIds).query(rs -> {
            heads.put(
                    rs.getObject("id", UUID.class),
                    new Head(rs.getBigDecimal("quantity"), rs.getBigDecimal("received")));
        });
        return heads;
    }

    private static String label(Step step) {
        return step.opNo() + " (" + step.name() + ") là " + plain(step.good());
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }
}
