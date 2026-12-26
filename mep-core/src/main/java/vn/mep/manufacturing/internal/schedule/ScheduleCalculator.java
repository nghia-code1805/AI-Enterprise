package vn.mep.manufacturing.internal.schedule;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.manufacturing.internal.order.RemainingWork;

/**
 * Phép xếp lịch xưởng (ADR 0065, thiết kế GĐ 5 lát 6 mục 4); thuần Java, tới phút. Ghim trước, rồi việc đang làm dở, rồi từng lệnh theo độ
 * gấp; mỗi công đoạn vào chỗ làm xong sớm nhất. Không thử lại để tìm phương án tốt hơn. Đối chiếu số xếp tay ở
 * {@code docs/phases/gd5/data/README.md} mục 12: đỏ thì xem lại phép tính, không sửa số.
 */
final class ScheduleCalculator {

    private static final DateTimeFormatter MOMENT = DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy");

    /** Giờ chuẩn nhân 60 phút nhân 100 phần trăm. */
    private static final BigDecimal MINUTES_AND_PERCENT = BigDecimal.valueOf(6000);

    /**
     * @param base    giờ gốc, tròn phút: không việc nào bắt đầu trước giờ này
     * @param centers trung tâm xếp được; công đoạn ở trung tâm không có mặt thì không xếp
     */
    record Input(LocalDateTime base, LocalDate until, Map<UUID, Center> centers, List<Job> jobs) {}

    /**
     * @param open  giờ mở cửa từ giờ gốc, chưa trừ bảo trì
     * @param lanes các chỗ làm, theo số từ 1
     */
    record Center(BigDecimal efficiencyPercent, WorkTime open, List<Lane> lanes) {}

    /** @param time giờ dùng được của chỗ làm, từ giờ gốc, đã trừ bảo trì và lúc máy dừng */
    record Lane(@Nullable UUID equipmentId, @Nullable String equipmentCode, WorkTime time) {}

    record Job(
            UUID orderId,
            String docNo,
            BigDecimal quantity,
            LocalDate startDate,
            LocalDate dueDate,
            @Nullable Integer priority,
            List<Operation> operations) {}

    /** @param hoursPerUnit giờ máy chuẩn của một sản phẩm, không có thì giờ công; 0 là không có giờ chuẩn */
    record Operation(
            UUID id,
            int opNo,
            UUID workCenterId,
            String workCenterCode,
            BigDecimal hoursPerUnit,
            BigDecimal good,
            BigDecimal rejected,
            @Nullable LocalDateTime pin) {}

    /** Một công đoạn có giờ; {@code laneNo} là 0 và {@code start} bằng {@code end} khi không có giờ chuẩn. */
    record Placed(
            UUID orderId,
            UUID operationId,
            UUID workCenterId,
            int laneNo,
            @Nullable UUID equipmentId,
            @Nullable String equipmentCode,
            BigDecimal quantity,
            LocalDateTime start,
            LocalDateTime end,
            long waitMinutes,
            boolean pinned) {}

    /**
     * @param finish       trống khi còn công đoạn chưa xếp được
     * @param late         chắc chắn trễ; {@code lateDays} trống khi trễ mà chưa rõ ngày xong
     * @param longestWait  trung tâm lệnh chờ lâu nhất; trống khi không chờ ở đâu
     * @param shortage     số sẽ thiếu vì hỏng
     */
    record Outcome(
            UUID orderId,
            @Nullable LocalDateTime finish,
            LocalDate dueDate,
            boolean late,
            @Nullable Integer lateDays,
            long waitMinutes,
            @Nullable UUID longestWait,
            BigDecimal shortage) {}

    /** Tải của một trung tâm ở các ca bắt đầu trong {@code day}. */
    record Load(UUID workCenterId, LocalDate day, int availableMinutes, int scheduledMinutes) {}

    record Issue(
            ScheduleIssueKind kind,
            @Nullable UUID orderId,
            @Nullable UUID operationId,
            @Nullable UUID workCenterId,
            String message) {}

    /** Trung tâm mà các lệnh trễ chờ nhiều nhất. */
    record Bottleneck(UUID workCenterId, long waitMinutes) {}

    record Result(
            List<Placed> operations,
            List<Outcome> orders,
            List<Load> load,
            List<Issue> issues,
            @Nullable Bottleneck bottleneck) {}

    /** Chỗ làm cùng các đoạn đã có việc: phút đầu → phút sau cuối trên trục {@link WorkTime}. */
    private static final class Booking {

        private final Lane lane;
        private final TreeMap<Integer, Integer> busy = new TreeMap<>();

        Booking(Lane lane) {
            this.lane = lane;
        }

        /** Phút bắt đầu sớm nhất từ {@code from} đủ trống trọn {@code minutes}; -1 khi không còn chỗ. */
        int earliest(int from, int minutes) {
            int at = from;
            for (Map.Entry<Integer, Integer> taken : busy.entrySet()) {
                if (taken.getKey() - at >= minutes) {
                    break;
                }
                at = Math.max(at, taken.getValue());
            }
            return lane.time().length() - at >= minutes ? at : -1;
        }
    }

    /** Chỗ đã đặt của một công đoạn. */
    private record Slot(int laneNo, Lane lane, int from, int to, LocalDateTime start, LocalDateTime end) {}

    /** Một lệnh đang xếp: số còn phải làm, thời gian chiếm và chỗ đã đặt của từng công đoạn. */
    private static final class Plan {

        private final Job job;
        private final List<BigDecimal> remaining;
        private final List<Integer> minutes = new ArrayList<>();
        private final List<@Nullable Slot> slots = new ArrayList<>();
        private final BigDecimal shortage;

        Plan(Job job, Map<UUID, Center> centers) {
            this.job = job;
            this.remaining = RemainingWork.of(
                    job.quantity(),
                    job.operations().stream()
                            .map(operation -> new RemainingWork.Done(operation.good(), operation.rejected()))
                            .toList());
            BigDecimal incoming = job.quantity();
            for (int i = 0; i < job.operations().size(); i++) {
                Operation operation = job.operations().get(i);
                BigDecimal left = remaining.get(i);
                incoming = operation.good().add(left);
                minutes.add(minutes(operation, left, centers.get(operation.workCenterId())));
                slots.add(null);
            }
            this.shortage = job.quantity().subtract(incoming).max(BigDecimal.ZERO);
        }

        /** Làm tròn lên phút. Trung tâm chưa khai năng lực thì coi hiệu suất là 100%: số này không dùng để đặt chỗ. */
        private static int minutes(Operation operation, BigDecimal quantity, @Nullable Center center) {
            BigDecimal percent = center == null ? BigDecimal.valueOf(100) : center.efficiencyPercent();
            BigDecimal[] parts = operation
                    .hoursPerUnit()
                    .multiply(quantity)
                    .multiply(MINUTES_AND_PERCENT)
                    .divideAndRemainder(percent);
            BigDecimal whole = parts[1].signum() > 0 ? parts[0].add(BigDecimal.ONE) : parts[0];
            // Dài hơn mọi lịch có thể có thì chỉ cần biết là quá dài.
            return whole.min(BigDecimal.valueOf(Integer.MAX_VALUE / 2)).intValue();
        }

        boolean hasWork() {
            return remaining.stream().anyMatch(left -> left.signum() > 0);
        }

        boolean needsLane(int index) {
            return remaining.get(index).signum() > 0 && minutes.get(index) > 0;
        }

        /** Đã báo sản lượng, còn việc, và mọi công đoạn trước đã xong. */
        boolean inProgress(int index) {
            Operation operation = job.operations().get(index);
            return needsLane(index)
                    && operation.good().add(operation.rejected()).signum() > 0
                    && remaining.subList(0, index).stream().noneMatch(left -> left.signum() > 0);
        }
    }

    private record Pinned(Plan plan, int index, LocalDateTime at) {}

    private final Input input;
    private final Map<UUID, List<Booking>> bookings = new HashMap<>();
    private final Map<UUID, Map<LocalDate, Integer>> scheduled = new HashMap<>();
    private final List<Placed> placed = new ArrayList<>();
    private final List<Outcome> outcomes = new ArrayList<>();
    private final List<Issue> issues = new ArrayList<>();

    /** Giờ chờ của các lệnh trễ theo trung tâm; giữ theo mã để hai nơi bằng nhau thì chọn mã nhỏ. */
    private final Map<UUID, Long> lateWaits = new HashMap<>();

    private final Map<UUID, String> codes = new HashMap<>();

    private ScheduleCalculator(Input input) {
        this.input = input;
        input.centers()
                .forEach((id, center) -> bookings.put(
                        id, center.lanes().stream().map(Booking::new).toList()));
    }

    static Result calculate(Input input) {
        return new ScheduleCalculator(input).run();
    }

    private Result run() {
        List<Plan> plans = input.jobs().stream()
                .sorted(Comparator.comparing(Job::priority, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Job::dueDate)
                        .thenComparing(Job::startDate)
                        .thenComparing(Job::docNo))
                .map(job -> new Plan(job, input.centers()))
                .filter(Plan::hasWork)
                .toList();
        placePinned(plans);
        for (Plan plan : plans) {
            for (int i = 0; i < plan.slots.size(); i++) {
                if (plan.slots.get(i) == null && plan.inProgress(i)) {
                    plan.slots.set(i, place(plan, i, input.base()));
                }
            }
        }
        plans.forEach(this::complete);
        return new Result(placed, outcomes, load(), issues, bottleneck());
    }

    private void placePinned(List<Plan> plans) {
        List<Pinned> pins = new ArrayList<>();
        for (Plan plan : plans) {
            for (int i = 0; i < plan.slots.size(); i++) {
                LocalDateTime pin = plan.job.operations().get(i).pin();
                if (pin != null && plan.needsLane(i)) {
                    pins.add(new Pinned(plan, i, pin));
                }
            }
        }
        // Sắp xếp ổn định: cùng giờ thì giữ thứ tự gấp của lệnh.
        pins.sort(Comparator.comparing(Pinned::at));
        for (Pinned pin : pins) {
            pin.plan().slots.set(pin.index(), place(pin.plan(), pin.index(), later(pin.at(), input.base())));
        }
    }

    /** Đặt vào chỗ làm xong sớm nhất từ {@code from}; {@code null} khi không xếp được. */
    private @Nullable Slot place(Plan plan, int index, LocalDateTime from) {
        UUID centerId = plan.job.operations().get(index).workCenterId();
        int minutes = plan.minutes.get(index);
        List<Booking> lanes = bookings.getOrDefault(centerId, List.of());
        Slot best = null;
        for (int i = 0; i < lanes.size(); i++) {
            WorkTime time = lanes.get(i).lane.time();
            int at = lanes.get(i).earliest(time.positionOf(from), minutes);
            if (at < 0) {
                continue;
            }
            LocalDateTime end = time.endOf(at + minutes);
            if (best == null || end.isBefore(best.end())) {
                best = new Slot(i + 1, lanes.get(i).lane, at, at + minutes, time.startOf(at), end);
            }
        }
        if (best != null) {
            lanes.get(best.laneNo() - 1).busy.put(best.from(), best.to());
            Map<LocalDate, Integer> days = scheduled.computeIfAbsent(centerId, key -> new HashMap<>());
            best.lane()
                    .time()
                    .minutesByDay(best.from(), best.to())
                    .forEach((day, taken) -> days.merge(day, taken, Integer::sum));
        }
        return best;
    }

    /** Xếp nốt các công đoạn còn lại của lệnh theo thứ tự rồi kết luận về lệnh. */
    private void complete(Plan plan) {
        Job job = plan.job;
        LocalDateTime earliest = later(input.base(), job.startDate().atStartOfDay());
        LocalDateTime previousEnd = input.base();
        boolean broken = false;
        boolean beyond = false;
        Map<UUID, Long> waits = new LinkedHashMap<>();
        for (int i = 0; i < job.operations().size(); i++) {
            if (plan.remaining.get(i).signum() == 0) {
                continue;
            }
            Operation operation = job.operations().get(i);
            codes.put(operation.workCenterId(), operation.workCenterCode());
            LocalDateTime ready = plan.inProgress(i) ? input.base() : later(earliest, previousEnd);
            if (!plan.needsLane(i)) {
                issue(ScheduleIssueKind.NO_STANDARD_TIME, job, operation, "không có giờ chuẩn nên coi là xong ngay.");
                if (!broken) {
                    previousEnd = ready;
                    placed.add(placed(job, operation, plan.remaining.get(i), null, ready, 0));
                }
                continue;
            }
            LocalDateTime pin = operation.pin();
            Slot slot = plan.slots.get(i);
            if (slot == null && !broken) {
                slot = place(plan, i, pin == null ? ready : later(pin, input.base()));
            }
            if (slot == null) {
                if (!broken) {
                    beyond = reportUnplaced(plan, i, ready, waits);
                }
                broken = true;
                continue;
            }
            if (pin != null) {
                checkPin(job, operation, pin, slot, broken, previousEnd);
            }
            // Giờ ghim muộn là ý của người lập lịch, không phải chờ máy.
            LocalDateTime wanted = pin == null ? ready : later(ready, pin);
            long wait = waitMinutes(operation, wanted, slot.start());
            waits.merge(operation.workCenterId(), wait, Long::sum);
            placed.add(placed(job, operation, plan.remaining.get(i), slot, slot.start(), wait));
            previousEnd = later(previousEnd, slot.end());
        }
        if (plan.shortage.signum() > 0) {
            issues.add(new Issue(
                    ScheduleIssueKind.SHORTAGE,
                    job.orderId(),
                    null,
                    null,
                    "Lệnh " + job.docNo() + " sẽ thiếu "
                            + plan.shortage.stripTrailingZeros().toPlainString() + " vì có hàng hỏng."));
        }
        conclude(plan, broken ? null : previousEnd, beyond, waits);
    }

    /** @return chắc chắn không xong trước ngày cuối (khác với không xếp được vì thiếu năng lực) */
    private boolean reportUnplaced(Plan plan, int index, LocalDateTime ready, Map<UUID, Long> waits) {
        Operation operation = plan.job.operations().get(index);
        Center center = input.centers().get(operation.workCenterId());
        if (center == null) {
            issue(
                    ScheduleIssueKind.NO_CAPACITY,
                    plan.job,
                    operation,
                    "không xếp được vì trung tâm chưa khai năng lực hoặc đã ngừng dùng.");
            return false;
        }
        issue(
                ScheduleIssueKind.BEYOND_HORIZON,
                plan.job,
                operation,
                "không xong trước ngày cuối " + input.until() + ".");
        // Máy rảnh thì kịp: lệnh kẹt vì phải chờ, nên phần chờ tính tới ngày cuối.
        boolean blocked = center.lanes().stream()
                .anyMatch(lane -> lane.time().length() - lane.time().positionOf(ready) >= plan.minutes.get(index));
        if (blocked) {
            long wait = (long) center.open().length() - center.open().positionOf(ready);
            waits.merge(operation.workCenterId(), wait, Long::sum);
        }
        return true;
    }

    private void checkPin(
            Job job, Operation operation, LocalDateTime pin, Slot slot, boolean broken, LocalDateTime previousEnd) {
        if (slot.start().isAfter(later(pin, input.base()))) {
            issue(
                    ScheduleIssueKind.PIN_MOVED,
                    job,
                    operation,
                    "ghim lúc " + MOMENT.format(pin) + " nhưng máy bận hoặc ngoài giờ làm nên dời tới "
                            + MOMENT.format(slot.start()) + ".");
        }
        if (broken) {
            issue(
                    ScheduleIssueKind.PIN_BEFORE_PREVIOUS,
                    job,
                    operation,
                    "đã ghim giờ nhưng công đoạn trước chưa xếp được.");
        } else if (slot.start().isBefore(previousEnd)) {
            issue(
                    ScheduleIssueKind.PIN_BEFORE_PREVIOUS,
                    job,
                    operation,
                    "bắt đầu theo giờ ghim lúc " + MOMENT.format(slot.start()) + ", trước khi công đoạn trước xong ("
                            + MOMENT.format(previousEnd) + ").");
        } else if (slot.start().toLocalDate().isBefore(job.startDate())) {
            issue(
                    ScheduleIssueKind.PIN_BEFORE_START,
                    job,
                    operation,
                    "bắt đầu theo giờ ghim trước ngày bắt đầu của lệnh, " + job.startDate() + ".");
        }
    }

    private void conclude(Plan plan, @Nullable LocalDateTime finish, boolean beyond, Map<UUID, Long> waits) {
        Job job = plan.job;
        Integer lateDays = null;
        boolean late;
        if (finish == null) {
            late = beyond && !job.dueDate().isAfter(input.until());
        } else {
            // Xong đúng 24 giờ là xong trong ngày đó.
            LocalDate finishDay = finish.minusMinutes(1).toLocalDate();
            lateDays = Math.max(0, Math.toIntExact(ChronoUnit.DAYS.between(job.dueDate(), finishDay)));
            late = lateDays > 0;
        }
        UUID longest = null;
        long most = 0;
        long total = 0;
        for (Map.Entry<UUID, Long> wait : waits.entrySet()) {
            total += wait.getValue();
            if (wait.getValue() > most) {
                most = wait.getValue();
                longest = wait.getKey();
            }
        }
        if (late) {
            waits.forEach((center, wait) -> lateWaits.merge(center, wait, Long::sum));
        }
        outcomes.add(new Outcome(job.orderId(), finish, job.dueDate(), late, lateDays, total, longest, plan.shortage));
    }

    private long waitMinutes(Operation operation, LocalDateTime from, LocalDateTime to) {
        Center center = input.centers().get(operation.workCenterId());
        if (center == null || !from.isBefore(to)) {
            return 0;
        }
        return (long) center.open().positionOf(to) - center.open().positionOf(from);
    }

    private List<Load> load() {
        List<Load> rows = new ArrayList<>();
        input.centers().forEach((id, center) -> {
            Map<LocalDate, Integer> available = new HashMap<>();
            for (Lane lane : center.lanes()) {
                lane.time()
                        .minutesByDay(0, lane.time().length())
                        .forEach((day, minutes) -> available.merge(day, minutes, Integer::sum));
            }
            Map<LocalDate, Integer> taken = scheduled.getOrDefault(id, Map.of());
            // Theo giờ mở cửa chứ không theo giờ còn lại: ngày mọi máy bảo trì vẫn hiện, với 0 giờ.
            for (LocalDate day :
                    center.open().minutesByDay(0, center.open().length()).keySet()) {
                rows.add(new Load(id, day, available.getOrDefault(day, 0), taken.getOrDefault(day, 0)));
            }
        });
        return rows;
    }

    private @Nullable Bottleneck bottleneck() {
        return lateWaits.entrySet().stream()
                .filter(entry -> entry.getValue() > 0)
                .min(Comparator.comparing(Map.Entry<UUID, Long>::getValue, Comparator.reverseOrder())
                        .thenComparing(entry -> String.valueOf(codes.get(entry.getKey()))))
                .map(entry -> new Bottleneck(entry.getKey(), entry.getValue()))
                .orElse(null);
    }

    private void issue(ScheduleIssueKind kind, Job job, Operation operation, String text) {
        issues.add(new Issue(
                kind,
                job.orderId(),
                operation.id(),
                operation.workCenterId(),
                "Lệnh " + job.docNo() + ", công đoạn " + operation.opNo() + " ở " + operation.workCenterCode() + " "
                        + text));
    }

    private static Placed placed(
            Job job, Operation operation, BigDecimal quantity, @Nullable Slot slot, LocalDateTime start, long wait) {
        return new Placed(
                job.orderId(),
                operation.id(),
                operation.workCenterId(),
                slot == null ? 0 : slot.laneNo(),
                slot == null ? null : slot.lane().equipmentId(),
                slot == null ? null : slot.lane().equipmentCode(),
                quantity,
                start,
                slot == null ? start : slot.end(),
                wait,
                slot != null && operation.pin() != null);
    }

    private static LocalDateTime later(LocalDateTime a, LocalDateTime b) {
        return a.isBefore(b) ? b : a;
    }
}
