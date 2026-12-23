package vn.mep.manufacturing.internal.routing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import vn.mep.manufacturing.internal.ProducedItems;
import vn.mep.manufacturing.internal.VersionStatus;
import vn.mep.manufacturing.internal.workcenter.WorkCenter;
import vn.mep.manufacturing.internal.workcenter.WorkCenterRepository;
import vn.mep.manufacturing.internal.workcenter.WorkCenterStatus;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportRowReader;
import vn.mep.platform.kernel.ImportRowReader.CodeLookup;
import vn.mep.platform.kernel.ImportRowReader.SeenKeys;
import vn.mep.platform.kernel.ImportTarget;

/**
 * Mẫu nhập quy trình công đoạn (thiết kế GĐ 3 mục 10): mỗi dòng tệp một công đoạn, các dòng cùng mã sản phẩm thành một quy trình nháp, công
 * đoạn xếp theo {@code op_no}. Mặt hàng còn bản nháp thì từ chối.
 */
@Component
class RoutingImportTarget implements ImportTarget {

    private static final int OPERATIONS_PER_ROUTING = 100;

    private static final String NOT_NEGATIVE = "phải là số không âm, tối đa bốn chữ số lẻ, dấu thập phân là dấu chấm";

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn(
                    "product_code",
                    true,
                    "Mã bán thành phẩm hoặc sản phẩm; các dòng cùng mã là một quy trình",
                    "SP-001"),
            new ImportColumn(
                    "effective_from", true, "Ngày hiệu lực yyyy-mm-dd, giống nhau trong một quy trình", "2026-01-01"),
            new ImportColumn("op_no", true, "Thứ tự công đoạn, số nguyên từ 1 đến 9999", "10"),
            new ImportColumn("op_name", true, "Tên công đoạn, tối đa 200 ký tự", "Cắt"),
            new ImportColumn("work_center_code", true, "Mã trung tâm công việc (đang dùng)", "CAT-01"),
            new ImportColumn("machine_hours", false, "Giờ máy chuẩn cho một sản phẩm, trống là 0", "0.1"),
            new ImportColumn("labor_hours", false, "Giờ công chuẩn cho một sản phẩm, trống là 0", "0.25"),
            new ImportColumn("piece_rate", false, "Đơn giá khoán cho một sản phẩm đạt (VND), trống là 0", "9000"));

    private final RoutingService service;
    private final RoutingRepository routings;
    private final WorkCenterRepository workCenters;
    private final MasterDataApi masterData;

    RoutingImportTarget(
            RoutingService service,
            RoutingRepository routings,
            WorkCenterRepository workCenters,
            MasterDataApi masterData) {
        this.service = service;
        this.routings = routings;
        this.workCenters = workCenters;
        this.masterData = masterData;
    }

    private record Row(UUID product, LocalDate effectiveFrom, int opNo, RoutingService.OperationInput operation) {}

    @Override
    public String kind() {
        return "ROUTING";
    }

    @Override
    public String displayName() {
        return "Quy trình công đoạn (routing)";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    @PreAuthorize("hasAuthority('manufacturing.routing:create')")
    public void authorize() {}

    @Override
    @PreAuthorize("hasAuthority('manufacturing.routing:create')")
    public List<ImportIssue> validate(List<ImportRecord> rows) {
        Parser parser = new Parser();
        List<ImportIssue> issues = new ArrayList<>();
        for (ImportRecord record : rows) {
            ImportRowReader row = new ImportRowReader(record);
            parser.parse(row);
            issues.addAll(row.issues());
        }
        return issues;
    }

    @Override
    @PreAuthorize("hasAuthority('manufacturing.routing:create')")
    public void commit(List<ImportRecord> rows) {
        Parser parser = new Parser();
        Map<UUID, List<Row>> byProduct = new LinkedHashMap<>();
        for (ImportRecord record : rows) {
            Row parsed = parser.parse(new ImportRowReader(record));
            if (parsed == null) {
                throw new IllegalStateException("Dòng " + record.rowNo() + " chưa qua kiểm tra");
            }
            byProduct
                    .computeIfAbsent(parsed.product(), key -> new ArrayList<>())
                    .add(parsed);
        }
        for (List<Row> routing : byProduct.values()) {
            Row first = routing.get(0);
            service.create(
                    first.product(),
                    new RoutingService.Content(
                            first.effectiveFrom(),
                            routing.stream()
                                    .sorted(Comparator.comparingInt(Row::opNo))
                                    .map(Row::operation)
                                    .toList()));
        }
    }

    /** Đọc và kiểm dòng của một lần nạp; giữ ngày của từng quy trình, số công đoạn đã gặp và bộ nhớ đệm tra mã. */
    private final class Parser {

        private final CodeLookup<ItemInfo> items = new CodeLookup<>(
                "mặt hàng", code -> masterData.itemIdByCode(code).flatMap(masterData::item));
        private final CodeLookup<WorkCenter> centers =
                new CodeLookup<>("trung tâm công việc", workCenters::findByCodeIgnoreCase);
        private final Map<UUID, LocalDate> dates = new HashMap<>();
        private final Map<UUID, Integer> counts = new HashMap<>();
        private final SeenKeys seen = new SeenKeys();

        @Nullable
        Row parse(ImportRowReader row) {
            String productCode = row.text("product_code", 50);
            LocalDate effectiveFrom = row.date("effective_from", true);
            BigDecimal opNo = row.decimal("op_no", true, 0, "phải là số nguyên từ 1 đến 9999");
            String name = row.text("op_name", 200);
            String centerCode = row.text("work_center_code", 50);
            BigDecimal machineHours = row.decimal("machine_hours", false, Amounts.QUANTITY_SCALE, NOT_NEGATIVE);
            BigDecimal laborHours = row.decimal("labor_hours", false, Amounts.QUANTITY_SCALE, NOT_NEGATIVE);
            BigDecimal pieceRate = row.decimal("piece_rate", false, Amounts.UNIT_PRICE_SCALE, NOT_NEGATIVE);
            if (opNo != null && (opNo.signum() == 0 || opNo.compareTo(BigDecimal.valueOf(9999)) > 0)) {
                row.issue("op_no", "phải là số nguyên từ 1 đến 9999");
            }
            ItemInfo product = productCode == null ? null : items.find(productCode, row, "product_code");
            String problem = product == null ? null : ProducedItems.problem(product);
            if (problem != null) {
                row.issue("product_code", problem);
            }
            WorkCenter center = centerCode == null ? null : centers.find(centerCode, row, "work_center_code");
            if (center != null && center.getStatus() != WorkCenterStatus.ACTIVE) {
                row.issue("work_center_code", "trung tâm công việc đã ngừng dùng");
            }
            if (!row.ok()
                    || product == null
                    || effectiveFrom == null
                    || opNo == null
                    || name == null
                    || center == null) {
                return null;
            }
            LocalDate first = dates.putIfAbsent(product.id(), effectiveFrom);
            if (first == null) {
                if (routings.existsByItemIdAndStatus(product.id(), VersionStatus.DRAFT)) {
                    row.issue("product_code", "mặt hàng còn một quy trình nháp: đưa vào dùng hoặc xóa bản nháp trước");
                }
            } else if (!first.equals(effectiveFrom)) {
                row.issue("effective_from", "phải giống các dòng trước của cùng quy trình");
            }
            if (counts.merge(product.id(), 1, Integer::sum) > OPERATIONS_PER_ROUTING) {
                row.issue("product_code", "một quy trình tối đa " + OPERATIONS_PER_ROUTING + " công đoạn");
            }
            Integer same = seen.record(product.id() + "|" + opNo.intValueExact(), row.rowNo());
            if (same != null) {
                row.issue("op_no", "trùng số công đoạn với dòng " + same);
            }
            return row.ok()
                    ? new Row(
                            product.id(),
                            effectiveFrom,
                            opNo.intValueExact(),
                            new RoutingService.OperationInput(
                                    name, center.requireId(), machineHours, laborHours, pieceRate))
                    : null;
        }
    }
}
