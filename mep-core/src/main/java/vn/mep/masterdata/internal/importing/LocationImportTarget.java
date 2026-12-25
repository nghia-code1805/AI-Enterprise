package vn.mep.masterdata.internal.importing;

import java.util.ArrayList;
import java.util.Comparator;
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
import vn.mep.masterdata.internal.org.OrgScope;
import vn.mep.masterdata.internal.warehouse.Location;
import vn.mep.masterdata.internal.warehouse.LocationRepository;
import vn.mep.masterdata.internal.warehouse.LocationService;
import vn.mep.masterdata.internal.warehouse.LocationType;
import vn.mep.masterdata.internal.warehouse.Warehouse;
import vn.mep.masterdata.internal.warehouse.WarehouseRepository;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportTarget;

/**
 * Nhập vị trí trong kho hàng loạt (GĐ 5 lát 5): mỗi dòng tạo một khu, kệ hoặc ô qua {@code LocationService.create}. Vị trí cha cho bằng
 * mã, đã có trong kho hoặc nằm ở một dòng bất kỳ của cùng tệp.
 */
@Component
class LocationImportTarget implements ImportTarget {

    private static final Pattern CODE = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]*$");

    private static final String PERMISSION = "masterdata.location:create";

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("warehouse_code", true, "Mã kho (đã tạo, đang dùng)", "KHO-NVL"),
            new ImportColumn("code", true, "Mã vị trí, duy nhất trong kho, tối đa 50 ký tự", "A-01"),
            new ImportColumn("name", true, "Tên vị trí, tối đa 200 ký tự", "Ô A-01"),
            new ImportColumn("type", true, "Loại: ZONE (khu), RACK (kệ) hoặc BIN (ô)", "BIN"),
            new ImportColumn(
                    "parent_code", false, "Mã vị trí cha; bỏ trống với khu, bắt buộc với kệ (cha là khu) và ô", "A"),
            new ImportColumn(
                    "pick_order", false, "Thứ tự đi lấy hàng, số nhỏ trước; bỏ trống thì đứng sau, theo mã", "10"));

    private final WarehouseRepository warehouses;
    private final LocationRepository locations;
    private final LocationService service;
    private final OrgScope scope;

    LocationImportTarget(
            WarehouseRepository warehouses, LocationRepository locations, LocationService service, OrgScope scope) {
        this.warehouses = warehouses;
        this.locations = locations;
        this.service = service;
        this.scope = scope;
    }

    private record Row(
            int rowNo,
            Warehouse warehouse,
            String code,
            String name,
            LocationType type,
            @Nullable String parentCode,
            @Nullable Integer pickOrder) {

        String key() {
            return LocationImportTarget.key(warehouse, code);
        }
    }

    @Override
    public String kind() {
        return "LOCATION";
    }

    @Override
    public String displayName() {
        return "Vị trí trong kho";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    @PreAuthorize("hasAuthority('masterdata.location:create')")
    public void authorize() {}

    @Override
    @PreAuthorize("hasAuthority('masterdata.location:create')")
    public List<ImportIssue> validate(List<ImportRecord> rows) {
        Map<String, Optional<Warehouse>> cache = new HashMap<>();
        List<RowReader> readers = new ArrayList<>();
        List<Row> parsed = new ArrayList<>();
        SeenKeys seen = new SeenKeys();
        Map<String, LocationType> inFile = new HashMap<>();
        for (ImportRecord record : rows) {
            RowReader reader = new RowReader(record);
            readers.add(reader);
            Row row = parse(reader, cache);
            if (row == null) {
                continue;
            }
            parsed.add(row);
            Integer same = seen.record(row.key(), row.rowNo());
            if (same != null) {
                reader.issue("code", "trùng mã với dòng " + same);
            } else if (locations.existsByWarehouseIdAndCodeIgnoreCase(
                    row.warehouse().requireId(), row.code())) {
                reader.issue("code", "mã đã được dùng trong kho này");
            } else {
                inFile.put(row.key(), row.type());
            }
        }
        Map<Integer, RowReader> byRow = new HashMap<>();
        readers.forEach(reader -> byRow.put(reader.rowNo(), reader));
        for (Row row : parsed) {
            String problem = parentProblem(row, inFile);
            RowReader reader = byRow.get(row.rowNo());
            if (problem != null && reader != null) {
                reader.issue("parent_code", problem);
            }
        }
        return readers.stream().flatMap(reader -> reader.issues().stream()).toList();
    }

    @Override
    @PreAuthorize("hasAuthority('masterdata.location:create')")
    public void commit(List<ImportRecord> rows) {
        Map<String, Optional<Warehouse>> cache = new HashMap<>();
        List<Row> parsed = new ArrayList<>();
        for (ImportRecord record : rows) {
            Row row = parse(new RowReader(record), cache);
            if (row == null) {
                throw new IllegalStateException("Dòng " + record.rowNo() + " chưa qua kiểm tra");
            }
            parsed.add(row);
        }
        // Khu trước, rồi kệ, rồi ô: vị trí cha phải có trước con dù tệp xếp thế nào.
        parsed.sort(Comparator.comparing(Row::type).thenComparing(Row::rowNo));
        for (Row row : parsed) {
            String parentCode = row.parentCode();
            service.create(
                    row.warehouse().requireId(),
                    row.code(),
                    row.name(),
                    row.type(),
                    parentCode == null
                            ? null
                            : locations
                                    .findByWarehouseIdAndCodeIgnoreCase(
                                            row.warehouse().requireId(), parentCode)
                                    .map(Location::requireId)
                                    .orElseThrow(() -> new IllegalStateException(
                                            "Dòng " + row.rowNo() + ": vị trí cha chưa qua kiểm tra")),
                    row.pickOrder());
        }
    }

    private @Nullable String parentProblem(Row row, Map<String, LocationType> inFile) {
        String parentCode = row.parentCode();
        if (row.type() == LocationType.ZONE) {
            return parentCode == null ? null : "khu là gốc của kho, không có vị trí cha";
        }
        if (parentCode == null) {
            return "bắt buộc nhập với kệ và ô";
        }
        LocationType parentType = inFile.get(key(row.warehouse(), parentCode));
        if (parentType == null) {
            Location parent = locations
                    .findByWarehouseIdAndCodeIgnoreCase(row.warehouse().requireId(), parentCode)
                    .orElse(null);
            if (parent == null) {
                return "không có vị trí mã \"" + parentCode + "\" trong kho này hoặc trong tệp";
            }
            if (parent.getStatus() != MasterStatus.ACTIVE) {
                return "vị trí cha \"" + parentCode + "\" đã ngừng dùng";
            }
            parentType = parent.getLocationType();
        }
        return row.type().allowedParents().contains(parentType)
                ? null
                : "vị trí loại " + row.type() + " không đặt được dưới vị trí loại " + parentType;
    }

    private @Nullable Row parse(RowReader reader, Map<String, Optional<Warehouse>> cache) {
        String warehouseCode = reader.text("warehouse_code", 50, null, "");
        String code = reader.text("code", 50, CODE, CustomerImportTarget.CODE_HINT);
        String name = reader.text("name", 200, null, "");
        LocationType type = reader.enumValue("type", LocationType.class, null);
        String parentCode = reader.optionalText("parent_code", 50, null, "");
        Integer pickOrder = reader.optionalInteger("pick_order", 0, 1_000_000);
        Warehouse warehouse = warehouseCode == null ? null : warehouse(warehouseCode, cache, reader);
        if (!reader.ok() || warehouse == null || code == null || name == null || type == null) {
            return null;
        }
        return new Row(reader.rowNo(), warehouse, code, name, type, parentCode, pickOrder);
    }

    private @Nullable Warehouse warehouse(String code, Map<String, Optional<Warehouse>> cache, RowReader reader) {
        Warehouse warehouse = cache.computeIfAbsent(
                        code.toLowerCase(Locale.ROOT), key -> warehouses.findByCodeIgnoreCase(code))
                .orElse(null);
        if (warehouse == null) {
            reader.issue("warehouse_code", "không có kho mã \"" + code + "\"");
            return null;
        }
        if (warehouse.getStatus() != MasterStatus.ACTIVE) {
            reader.issue("warehouse_code", "kho \"" + code + "\" đã ngừng dùng");
            return null;
        }
        try {
            scope.requireWriteScope(PERMISSION, warehouse.getOrgUnitId(), "kho \"" + warehouse.getName() + "\"");
        } catch (BusinessException outOfScope) {
            reader.issue("warehouse_code", "kho \"" + code + "\" ngoài phạm vi đơn vị của bạn");
            return null;
        }
        return warehouse;
    }

    private static String key(Warehouse warehouse, String code) {
        return warehouse.requireId() + "/" + code.toLowerCase(Locale.ROOT);
    }
}
