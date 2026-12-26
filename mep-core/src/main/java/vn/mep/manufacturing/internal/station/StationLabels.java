package vn.mep.manufacturing.internal.station;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.EmployeeInfo;
import vn.mep.hr.HrApi;
import vn.mep.platform.PlatformApi;

/** Tên người, lệnh và công đoạn để hiện dòng việc ở trạm. Chỉ đọc, không kiểm quyền. */
@Component
@Transactional(readOnly = true)
public class StationLabels {

    private final JdbcClient jdbc;
    private final HrApi hr;
    private final PlatformApi platform;

    StationLabels(JdbcClient jdbc, HrApi hr, PlatformApi platform) {
        this.jdbc = jdbc;
        this.hr = hr;
        this.platform = platform;
    }

    /** Công đoạn của một lệnh. */
    public record OperationLabel(UUID operationId, @Nullable String orderNo, int opNo, String name) {}

    /** @param editors tên tài khoản của người sửa sau cùng */
    public record Labels(
            Map<UUID, EmployeeInfo> employees, Map<UUID, OperationLabel> operations, Map<UUID, String> editors) {

        public String employeeCode(UUID id) {
            EmployeeInfo employee = employees.get(id);
            return employee == null ? "" : employee.code();
        }

        public String fullName(UUID id) {
            EmployeeInfo employee = employees.get(id);
            return employee == null ? "" : employee.fullName();
        }

        public OperationLabel operation(UUID id) {
            return Objects.requireNonNull(operations.get(id), "operation");
        }

        /** Ví dụ {@code NV05, LSX-2027-000001 công đoạn 1}. */
        public String text(UUID employeeId, UUID operationId) {
            OperationLabel operation = operation(operationId);
            return employeeCode(employeeId) + ", " + operation.orderNo() + " công đoạn " + operation.opNo();
        }
    }

    public Labels of(Collection<StationEntry> entries) {
        return of(
                entries.stream().map(StationEntry::getEmployeeId).collect(Collectors.toSet()),
                entries.stream().map(StationEntry::getOperationId).collect(Collectors.toSet()),
                entries.stream()
                        .map(StationEntry::getChangedBy)
                        .filter(Objects::nonNull)
                        .collect(Collectors.toSet()));
    }

    Labels of(Set<UUID> employeeIds, Set<UUID> operationIds, Set<UUID> userIds) {
        List<OperationLabel> operations = operationIds.isEmpty()
                ? List.of()
                : jdbc.sql("""
                                select op.id, o.doc_no, op.op_no, op.name from mfg.production_order_operation op
                                    join mfg.production_order o on o.id = op.production_order_id where op.id in (:ids)
                                """)
                        .param("ids", operationIds)
                        .query((rs, row) -> new OperationLabel(
                                rs.getObject("id", UUID.class),
                                rs.getString("doc_no"),
                                rs.getInt("op_no"),
                                rs.getString("name")))
                        .list();
        return new Labels(
                hr.employees(employeeIds),
                operations.stream().collect(Collectors.toMap(OperationLabel::operationId, label -> label)),
                platform.userNames(userIds));
    }
}
