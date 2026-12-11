package vn.mep.masterdata.internal.importing;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.masterdata.internal.org.OrgUnit;
import vn.mep.masterdata.internal.org.OrgUnitRepository;
import vn.mep.masterdata.internal.warehouse.WarehouseRepository;
import vn.mep.masterdata.internal.warehouse.WarehouseService;
import vn.mep.masterdata.internal.warehouse.WarehouseType;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportTarget;

/**
 * Nhập kho hàng loạt (ADR 0030): mỗi dòng tạo một kho qua {@code WarehouseService.create}; đơn vị sở hữu cho bằng mã đơn vị tổ chức
 * (đã có, đang dùng). Vị trí trong kho không nhập hàng loạt (làm tay, có lọc theo phạm vi đơn vị).
 */
@Component
class WarehouseImportTarget implements ImportTarget {

    private static final Pattern CODE = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]*$");

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("code", true, "Mã kho, duy nhất trong doanh nghiệp, tối đa 50 ký tự", "KHO-NVL"),
            new ImportColumn("name", true, "Tên kho, tối đa 200 ký tự", "Kho nguyên vật liệu"),
            new ImportColumn(
                    "type",
                    false,
                    "Loại kho: STANDARD, CONSIGNMENT, WORK_IN_PROGRESS hoặc DEFECTIVE (bỏ trống là STANDARD)",
                    "STANDARD"),
            new ImportColumn("org_unit_code", true, "Mã đơn vị tổ chức sở hữu kho (đơn vị đã tạo, đang dùng)", "NM01"),
            new ImportColumn("address", false, "Địa chỉ, tối đa 500 ký tự", "Nhà máy 1, Bình Dương"));

    private final WarehouseRepository warehouses;
    private final OrgUnitRepository orgUnits;
    private final WarehouseService service;

    WarehouseImportTarget(WarehouseRepository warehouses, OrgUnitRepository orgUnits, WarehouseService service) {
        this.warehouses = warehouses;
        this.orgUnits = orgUnits;
        this.service = service;
    }

    @Override
    public String kind() {
        return "WAREHOUSE";
    }

    @Override
    public String displayName() {
        return "Kho";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    @PreAuthorize("hasAuthority('masterdata.warehouse:create')")
    public void authorize() {}

    @Override
    @PreAuthorize("hasAuthority('masterdata.warehouse:create')")
    public List<ImportIssue> validate(List<ImportRecord> rows) {
        List<ImportIssue> issues = new ArrayList<>();
        SeenKeys codes = new SeenKeys();
        Map<String, Optional<OrgUnit>> orgCache = new HashMap<>();
        for (ImportRecord record : rows) {
            RowReader row = new RowReader(record);
            Parsed parsed = parse(row);
            if (parsed != null) {
                Integer same = codes.record(parsed.code(), row.rowNo());
                if (same != null) {
                    row.issue("code", "trùng mã với dòng " + same);
                } else if (warehouses.existsByCodeIgnoreCase(parsed.code())) {
                    row.issue("code", "mã đã được dùng");
                }
                resolveOrg(parsed.orgUnitCode(), orgCache, row);
            }
            issues.addAll(row.issues());
        }
        return issues;
    }

    @Override
    @PreAuthorize("hasAuthority('masterdata.warehouse:create')")
    public void commit(List<ImportRecord> rows) {
        Map<String, Optional<OrgUnit>> orgCache = new HashMap<>();
        for (ImportRecord record : rows) {
            RowReader row = new RowReader(record);
            Parsed parsed = parse(row);
            OrgUnit org = parsed == null ? null : resolveOrg(parsed.orgUnitCode(), orgCache, row);
            if (parsed == null || org == null) {
                throw new IllegalStateException("Dòng " + record.rowNo() + " chưa qua kiểm tra");
            }
            service.create(parsed.code(), parsed.name(), parsed.type(), org.requireId(), parsed.address());
        }
    }

    private @Nullable OrgUnit resolveOrg(String code, Map<String, Optional<OrgUnit>> cache, RowReader row) {
        Optional<OrgUnit> found =
                cache.computeIfAbsent(code.toLowerCase(Locale.ROOT), k -> orgUnits.findByCodeIgnoreCase(code));
        if (found.isEmpty()) {
            row.issue("org_unit_code", "không có đơn vị tổ chức mã \"" + code + "\"");
            return null;
        }
        if (found.get().getStatus() != MasterStatus.ACTIVE) {
            row.issue("org_unit_code", "đơn vị tổ chức \"" + code + "\" đã ngừng dùng");
            return null;
        }
        return found.get();
    }

    private static @Nullable Parsed parse(RowReader row) {
        String code = row.text("code", 50, CODE, CustomerImportTarget.CODE_HINT);
        String name = row.text("name", 200, null, "");
        WarehouseType type = row.enumValue("type", WarehouseType.class, WarehouseType.STANDARD);
        String orgUnitCode = row.text("org_unit_code", 50, null, "");
        String address = row.optionalText("address", 500, null, "");
        if (!row.ok() || code == null || name == null || type == null || orgUnitCode == null) {
            return null;
        }
        return new Parsed(code, name, type, orgUnitCode, address);
    }

    private record Parsed(
            String code,
            String name,
            WarehouseType type,
            String orgUnitCode,
            @Nullable String address) {}
}
