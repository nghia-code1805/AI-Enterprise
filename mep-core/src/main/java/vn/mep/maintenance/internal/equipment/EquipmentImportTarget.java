package vn.mep.maintenance.internal.equipment;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import vn.mep.accounting.AccountingApi;
import vn.mep.manufacturing.ManufacturingApi;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportRowReader;
import vn.mep.platform.kernel.ImportRowReader.CodeLookup;
import vn.mep.platform.kernel.ImportRowReader.SeenKeys;
import vn.mep.platform.kernel.ImportTarget;
import vn.mep.platform.kernel.OrgUnitDirectory;

/** Mẫu nhập thiết bị; ghi qua {@link EquipmentService}. */
@Component
class EquipmentImportTarget implements ImportTarget {

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("code", true, "Mã thiết bị, không đổi sau khi tạo", "M-CNC-01"),
            new ImportColumn("name", true, "Tên thiết bị", "Máy tiện CNC số 1"),
            new ImportColumn(
                    "org_unit_code", true, "Mã đơn vị giữ thiết bị; có trung tâm thì là phân xưởng của nó", "PX1"),
            new ImportColumn("work_center_code", false, "Mã trung tâm công việc", "TT1"),
            new ImportColumn("fixed_asset_code", false, "Mã thẻ tài sản cố định", ""),
            new ImportColumn("serial_no", false, "Số máy của hãng", ""),
            new ImportColumn("in_service_on", false, "Ngày đưa vào dùng, dạng yyyy-mm-dd", "2026-01-15"));

    private static final Map<String, String> COLUMN_OF_FIELD = Map.of(
            "orgUnitId", "org_unit_code", "workCenterId", "work_center_code", "fixedAssetId", "fixed_asset_code");

    private final EquipmentService service;
    private final OrgUnitDirectory orgUnits;
    private final ManufacturingApi manufacturing;
    private final AccountingApi accounting;

    EquipmentImportTarget(
            EquipmentService service,
            OrgUnitDirectory orgUnits,
            ManufacturingApi manufacturing,
            AccountingApi accounting) {
        this.service = service;
        this.orgUnits = orgUnits;
        this.manufacturing = manufacturing;
        this.accounting = accounting;
    }

    private record Row(String code, Equipment.Content content) {}

    private record Codes(CodeLookup<UUID> units, CodeLookup<UUID> centers, CodeLookup<UUID> assets) {}

    @Override
    public String kind() {
        return "EQUIPMENT";
    }

    @Override
    public String displayName() {
        return "Thiết bị";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    @PreAuthorize("hasAuthority('maintenance.equipment:create')")
    public void authorize() {}

    @Override
    @PreAuthorize("hasAuthority('maintenance.equipment:create')")
    public List<ImportIssue> validate(List<ImportRecord> rows) {
        Codes codes = codes();
        SeenKeys seen = new SeenKeys();
        List<ImportIssue> issues = new ArrayList<>();
        for (ImportRecord record : rows) {
            ImportRowReader reader = new ImportRowReader(record);
            Row row = parse(reader, codes);
            if (row != null) {
                Integer same = seen.record(row.code(), reader.rowNo());
                if (same != null) {
                    reader.issue("code", "trùng mã với dòng " + same);
                } else if (service.codeTaken(row.code())) {
                    reader.issue("code", "mã đã được dùng");
                }
                service.violations(row.content(), null)
                        .forEach(violation -> reader.issue(
                                COLUMN_OF_FIELD.getOrDefault(violation.field(), "code"), violation.message()));
            }
            issues.addAll(reader.issues());
        }
        return issues;
    }

    @Override
    @PreAuthorize("hasAuthority('maintenance.equipment:create')")
    public void commit(List<ImportRecord> rows) {
        Codes codes = codes();
        for (ImportRecord record : rows) {
            Row row = parse(new ImportRowReader(record), codes);
            if (row == null) {
                throw new IllegalStateException("Dòng " + record.rowNo() + " chưa qua kiểm tra");
            }
            service.create(row.code(), row.content());
        }
    }

    private Codes codes() {
        return new Codes(
                new CodeLookup<>("đơn vị", orgUnits::idByCode),
                new CodeLookup<>("trung tâm công việc", manufacturing::workCenterIdByCode),
                new CodeLookup<>("thẻ tài sản cố định", accounting::fixedAssetIdByCode));
    }

    private static @Nullable Row parse(ImportRowReader reader, Codes codes) {
        String code = reader.text("code", 50);
        if (code != null && !code.matches(EquipmentController.CODE_PATTERN)) {
            reader.issue("code", "chỉ gồm chữ không dấu, số và . _ / -, bắt đầu bằng chữ hoặc số");
        }
        String name = reader.text("name", 200);
        String unitCode = reader.text("org_unit_code", 50);
        String centerCode = reader.optionalText("work_center_code", 50);
        String assetCode = reader.optionalText("fixed_asset_code", 50);
        String serialNo = reader.optionalText("serial_no", 100);
        LocalDate inServiceOn = reader.date("in_service_on", false);
        UUID unit = unitCode == null ? null : codes.units().find(unitCode, reader, "org_unit_code");
        UUID center = centerCode == null ? null : codes.centers().find(centerCode, reader, "work_center_code");
        UUID asset = assetCode == null ? null : codes.assets().find(assetCode, reader, "fixed_asset_code");
        if (!reader.ok() || code == null || name == null || unit == null) {
            return null;
        }
        return new Row(code, new Equipment.Content(name, unit, center, asset, serialNo, inServiceOn));
    }
}
