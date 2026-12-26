package vn.mep.manufacturing.internal.schedule;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.WorkShift;
import vn.mep.manufacturing.MachineAvailability;
import vn.mep.manufacturing.internal.workcenter.CenterCalendar;
import vn.mep.manufacturing.internal.workcenter.CenterCalendars;

/** Đọc đầu vào của lần xếp lịch: lệnh đã duyệt chưa đóng, năng lực và lịch của trung tâm, máy và phiếu bảo trì. Chỉ đọc. */
@Component
class ScheduleInputs {

    private final JdbcClient jdbc;
    private final CenterCalendars calendars;
    private final MachineAvailability machines;

    ScheduleInputs(JdbcClient jdbc, CenterCalendars calendars, MachineAvailability machines) {
        this.jdbc = jdbc;
        this.calendars = calendars;
        this.machines = machines;
    }

    /** @param issues vấn đề thấy lúc đọc: ca, máy, lệnh không có quy trình */
    record Read(ScheduleCalculator.Input input, List<ScheduleCalculator.Issue> issues) {}

    private record OrderRow(ScheduleCalculator.Job job, ScheduleCalculator.@Nullable Operation operation) {}

    @Transactional(propagation = Propagation.MANDATORY)
    Read read(LocalDateTime base, LocalDate until, ZoneId zone) {
        List<ScheduleCalculator.Issue> issues = new ArrayList<>();
        Map<UUID, ScheduleCalculator.Center> centers = centers(base, until, zone, issues);
        return new Read(new ScheduleCalculator.Input(base, until, centers, jobs(zone, issues)), issues);
    }

    private Map<UUID, ScheduleCalculator.Center> centers(
            LocalDateTime base, LocalDate until, ZoneId zone, List<ScheduleCalculator.Issue> issues) {
        // Ca đêm bắt đầu hôm qua có thể còn làm ở giờ gốc.
        LocalDate first = base.toLocalDate().minusDays(1);
        List<CenterCalendars.Declared> declared = calendars.active(first, until);
        Map<UUID, List<MachineAvailability.Machine>> byCenter = machines
                .machines(declared.stream()
                        .map(center -> center.capacity().getWorkCenterId())
                        .collect(Collectors.toSet()))
                .stream()
                .collect(Collectors.groupingBy(MachineAvailability.Machine::workCenterId));
        Map<UUID, ScheduleCalculator.Center> centers = new LinkedHashMap<>();
        for (CenterCalendars.Declared center : declared) {
            UUID id = center.capacity().getWorkCenterId();
            WorkTime open = WorkTime.of(center.calendar(), first, until);
            checkShifts(id, center, issues);
            checkOverlap(id, center, first, until, issues);
            List<ScheduleCalculator.Lane> lanes = new MachineTimes(id, center.code(), open, base, zone, issues)
                    .lanes(center.capacity().values().machineCount(), byCenter.getOrDefault(id, List.of()));
            centers.put(
                    id,
                    new ScheduleCalculator.Center(
                            center.capacity().values().efficiencyPercent(), open.startingAt(base), lanes));
        }
        return centers;
    }

    /** Nhân sự sửa ca không biết xưởng nào đang dùng nên chỗ sai chỉ thấy ở đây. Vẫn xếp theo ca đó. */
    private static void checkShifts(
            UUID centerId, CenterCalendars.Declared center, List<ScheduleCalculator.Issue> issues) {
        CenterCalendar calendar = center.calendar();
        Set<WorkShift> shifts = new HashSet<>(calendar.shifts());
        calendar.ownDays().values().forEach(shifts::addAll);
        shifts.stream().sorted(Comparator.comparing(WorkShift::code)).forEach(shift -> {
            String problem = !shift.active()
                    ? "đã ngừng dùng"
                    : shift.breakMinutes() > 0 && shift.breakStartMinute() == null
                            ? "có nghỉ giữa giờ mà chưa khai giờ bắt đầu nghỉ"
                            : null;
            if (problem != null) {
                issues.add(new ScheduleCalculator.Issue(
                        ScheduleIssueKind.SHIFT_INVALID,
                        null,
                        null,
                        centerId,
                        "Ca " + shift.code() + " của trung tâm " + center.code() + " " + problem
                                + "; hãy khai lại năng lực."));
            }
        });
    }

    /** Phần chồng nhau chỉ được tính một lần, xem {@link WorkTime#of}. */
    private static void checkOverlap(
            UUID centerId,
            CenterCalendars.Declared center,
            LocalDate first,
            LocalDate until,
            List<ScheduleCalculator.Issue> issues) {
        LocalDateTime closed = LocalDateTime.MIN;
        for (LocalDate day = first; !day.isAfter(until); day = day.plusDays(1)) {
            for (CenterCalendar.OpenTime open : center.calendar().windows(day)) {
                if (open.start().isBefore(closed)) {
                    issues.add(new ScheduleCalculator.Issue(
                            ScheduleIssueKind.SHIFT_INVALID,
                            null,
                            null,
                            centerId,
                            "Các ca của trung tâm " + center.code() + " chồng giờ nhau từ ngày " + day
                                    + ", giờ chồng chỉ tính một lần; hãy khai lại năng lực."));
                    return;
                }
                closed = open.end();
            }
        }
    }

    /** Một câu truy vấn cho cả lệnh lẫn công đoạn để hai bên cùng một thời điểm. */
    private List<ScheduleCalculator.Job> jobs(ZoneId zone, List<ScheduleCalculator.Issue> issues) {
        List<OrderRow> rows = jdbc.sql("""
                        select o.id, o.doc_no, o.quantity, o.start_date, o.due_date, p.priority,
                            op.id as operation_id, op.op_no, op.work_center_id, w.code as work_center_code,
                            case when op.machine_hours > 0 then op.machine_hours else op.labor_hours end as hours,
                            op.good_quantity, op.rejected_quantity, pin.start_at
                        from mfg.production_order o
                            left join mfg.schedule_priority p on p.production_order_id = o.id
                            left join mfg.production_order_operation op on op.production_order_id = o.id
                            left join mfg.work_center w on w.id = op.work_center_id
                            left join mfg.schedule_pin pin on pin.production_order_operation_id = op.id
                        where o.status = 'APPROVED' and o.closed_on is null
                            and (op.id is not null or o.quantity > o.received_quantity + o.rejected_quantity)
                        order by o.doc_no, o.id, op.op_no
                        """)
                .query((rs, row) -> {
                    UUID operationId = rs.getObject("operation_id", UUID.class);
                    Timestamp pin = rs.getTimestamp("start_at");
                    BigDecimal quantity = rs.getBigDecimal("quantity");
                    return new OrderRow(
                            new ScheduleCalculator.Job(
                                    rs.getObject("id", UUID.class),
                                    rs.getString("doc_no"),
                                    quantity,
                                    rs.getObject("start_date", LocalDate.class),
                                    rs.getObject("due_date", LocalDate.class),
                                    rs.getObject("priority", Integer.class),
                                    List.of()),
                            operationId == null
                                    ? null
                                    : new ScheduleCalculator.Operation(
                                            operationId,
                                            rs.getInt("op_no"),
                                            rs.getObject("work_center_id", UUID.class),
                                            rs.getString("work_center_code"),
                                            rs.getBigDecimal("hours"),
                                            rs.getBigDecimal("good_quantity"),
                                            rs.getBigDecimal("rejected_quantity"),
                                            pin == null ? null : LocalDateTime.ofInstant(pin.toInstant(), zone)));
                })
                .list();
        Map<UUID, ScheduleCalculator.Job> orders = new LinkedHashMap<>();
        Map<UUID, List<ScheduleCalculator.Operation>> operations = new LinkedHashMap<>();
        for (OrderRow row : rows) {
            ScheduleCalculator.Job job = row.job();
            orders.putIfAbsent(job.orderId(), job);
            ScheduleCalculator.Operation operation = row.operation();
            if (operation == null) {
                issues.add(new ScheduleCalculator.Issue(
                        ScheduleIssueKind.NO_ROUTING,
                        job.orderId(),
                        null,
                        null,
                        "Lệnh " + job.docNo() + " không có quy trình nên không xếp lịch được."));
            } else {
                operations
                        .computeIfAbsent(job.orderId(), key -> new ArrayList<>())
                        .add(operation);
            }
        }
        return operations.entrySet().stream()
                .map(entry -> {
                    ScheduleCalculator.Job job = Objects.requireNonNull(orders.get(entry.getKey()));
                    return new ScheduleCalculator.Job(
                            job.orderId(),
                            job.docNo(),
                            job.quantity(),
                            job.startDate(),
                            job.dueDate(),
                            job.priority(),
                            List.copyOf(entry.getValue()));
                })
                .toList();
    }
}
