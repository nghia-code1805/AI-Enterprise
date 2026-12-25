package vn.mep.maintenance.internal.plan;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import vn.mep.maintenance.internal.UsageStatus;
import vn.mep.maintenance.internal.equipment.Equipment;
import vn.mep.maintenance.internal.equipment.EquipmentController;
import vn.mep.maintenance.internal.equipment.EquipmentRepository;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportRowReader;
import vn.mep.platform.kernel.ImportRowReader.CodeLookup;
import vn.mep.platform.kernel.ImportRowReader.SeenKeys;
import vn.mep.platform.kernel.ImportTarget;

/** Mẫu nhập kế hoạch bảo trì của thiết bị đã khai; ghi qua {@link MaintenancePlanService}. */
@Component
class MaintenancePlanImportTarget implements ImportTarget {

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("code", true, "Mã kế hoạch, không đổi sau khi tạo", "BT-CNC-01-30N"),
            new ImportColumn("name", true, "Tên kế hoạch", "Bảo dưỡng 30 ngày"),
            new ImportColumn("equipment_code", true, "Mã thiết bị (đang dùng)", "M-CNC-01"),
            new ImportColumn("work_content", true, "Việc phải làm", "Thay dầu, kiểm tra dây đai"),
            new ImportColumn("interval_days", false, "Chu kỳ theo ngày (1–3650); có số ngày, số giờ hoặc cả hai", "30"),
            new ImportColumn("interval_hours", false, "Chu kỳ theo giờ máy", ""),
            new ImportColumn(
                    "hour_source", false, "Nguồn giờ: METER (đồng hồ) hoặc WORK_CENTER (phiếu báo công đoạn)", ""),
            new ImportColumn("lead_days", false, "Lập phiếu trước hạn mấy ngày (0–60); trống là 0", "5"),
            new ImportColumn("estimated_hours", false, "Số giờ dự kiến làm", "4"),
            new ImportColumn("last_done_on", true, "Ngày làm gần nhất, dạng yyyy-mm-dd", "2026-12-15"),
            new ImportColumn("next_due_on", false, "Ngày tới hạn đặt tay; trống là ngày làm gần nhất cộng chu kỳ", ""));

    private static final Map<String, String> COLUMN_OF_FIELD = Map.of(
            "equipmentId", "equipment_code",
            "intervalDays", "interval_days",
            "hourSource", "hour_source",
            "leadDays", "lead_days",
            "cycleStartOn", "last_done_on",
            "nextDueOn", "next_due_on");

    private final MaintenancePlanService service;
    private final EquipmentRepository equipment;

    MaintenancePlanImportTarget(MaintenancePlanService service, EquipmentRepository equipment) {
        this.service = service;
        this.equipment = equipment;
    }

    private record Row(String code, UUID equipmentId, MaintenancePlan.Content content) {}

    @Override
    public String kind() {
        return "MAINTENANCE_PLAN";
    }

    @Override
    public String displayName() {
        return "Kế hoạch bảo trì";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    @PreAuthorize("hasAuthority('maintenance.plan:create')")
    public void authorize() {}

    @Override
    @PreAuthorize("hasAuthority('maintenance.plan:create')")
    public List<ImportIssue> validate(List<ImportRecord> rows) {
        CodeLookup<UUID> machines = machines();
        SeenKeys seen = new SeenKeys();
        List<ImportIssue> issues = new ArrayList<>();
        for (ImportRecord record : rows) {
            ImportRowReader reader = new ImportRowReader(record);
            Row row = parse(reader, machines);
            if (row != null) {
                Integer same = seen.record(row.code(), reader.rowNo());
                if (same != null) {
                    reader.issue("code", "trùng mã với dòng " + same);
                } else if (service.codeTaken(row.code())) {
                    reader.issue("code", "mã đã được dùng");
                }
                service.violations(row.equipmentId(), row.content(), UsageStatus.ACTIVE)
                        .forEach(violation -> reader.issue(
                                COLUMN_OF_FIELD.getOrDefault(violation.field(), "code"), violation.message()));
            }
            issues.addAll(reader.issues());
        }
        return issues;
    }

    @Override
    @PreAuthorize("hasAuthority('maintenance.plan:create')")
    public void commit(List<ImportRecord> rows) {
        CodeLookup<UUID> machines = machines();
        for (ImportRecord record : rows) {
            Row row = parse(new ImportRowReader(record), machines);
            if (row == null) {
                throw new IllegalStateException("Dòng " + record.rowNo() + " chưa qua kiểm tra");
            }
            service.create(row.code(), row.equipmentId(), row.content());
        }
    }

    private CodeLookup<UUID> machines() {
        return new CodeLookup<>("thiết bị", code -> equipment.ofCode(code).map(Equipment::requireId));
    }

    private static @Nullable Row parse(ImportRowReader reader, CodeLookup<UUID> machines) {
        String code = reader.text("code", 50);
        if (code != null && !code.matches(EquipmentController.CODE_PATTERN)) {
            reader.issue("code", "chỉ gồm chữ không dấu, số và . _ / -, bắt đầu bằng chữ hoặc số");
        }
        String name = reader.text("name", 200);
        String machineCode = reader.text("equipment_code", 50);
        String work = reader.text("work_content", 1000);
        Integer days = integer(reader, "interval_days", 1, 3650);
        BigDecimal hours = reader.decimal("interval_hours", false, 4, "phải là số giờ lớn hơn 0, tối đa bốn chữ số lẻ");
        if (hours != null && hours.signum() == 0) {
            reader.issue("interval_hours", "phải là số giờ lớn hơn 0, tối đa bốn chữ số lẻ");
        }
        HourSource source = source(reader);
        Integer lead = integer(reader, "lead_days", 0, 60);
        BigDecimal estimated =
                reader.decimal("estimated_hours", false, 4, "phải là số giờ không âm, tối đa bốn chữ số lẻ");
        LocalDate lastDone = reader.date("last_done_on", true);
        LocalDate nextDue = reader.date("next_due_on", false);
        UUID machine = machineCode == null ? null : machines.find(machineCode, reader, "equipment_code");
        if (!reader.ok() || code == null || name == null || work == null || machine == null || lastDone == null) {
            return null;
        }
        return new Row(
                code,
                machine,
                new MaintenancePlan.Content(
                        name, work, days, hours, source, lead == null ? 0 : lead, estimated, lastDone, nextDue));
    }

    private static @Nullable HourSource source(ImportRowReader reader) {
        String text = reader.optionalText("hour_source", 20);
        if (text == null) {
            return null;
        }
        return switch (text) {
            case "METER" -> HourSource.METER;
            case "WORK_CENTER" -> HourSource.WORK_CENTER;
            default -> {
                reader.issue("hour_source", "chỉ nhận METER hoặc WORK_CENTER");
                yield null;
            }
        };
    }

    private static @Nullable Integer integer(ImportRowReader reader, String column, int min, int max) {
        String message = "phải là số nguyên từ " + min + " tới " + max;
        BigDecimal value = reader.decimal(column, false, 0, message);
        if (value == null) {
            return null;
        }
        if (value.compareTo(BigDecimal.valueOf(min)) < 0 || value.compareTo(BigDecimal.valueOf(max)) > 0) {
            reader.issue(column, message);
            return null;
        }
        return value.intValueExact();
    }
}
