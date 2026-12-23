package vn.mep.manufacturing.internal.bom;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import vn.mep.manufacturing.internal.VersionStatus;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportRowReader;
import vn.mep.platform.kernel.ImportRowReader.CodeLookup;
import vn.mep.platform.kernel.ImportTarget;

/**
 * Mẫu nhập BOM (thiết kế GĐ 3 mục 10): mỗi dòng tệp một dòng định mức, các dòng cùng mã sản phẩm thành một BOM nháp. Mặt hàng còn bản nháp
 * thì từ chối, để nạp lại tệp đã sửa không sinh hai bản.
 */
@Component
class BomImportTarget implements ImportTarget {

    private static final int LINES_PER_BOM = 500;

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn(
                    "product_code",
                    true,
                    "Mã bán thành phẩm hoặc sản phẩm làm ra; các dòng cùng mã là một BOM",
                    "SP-001"),
            new ImportColumn(
                    "effective_from", true, "Ngày hiệu lực yyyy-mm-dd, giống nhau trong một BOM", "2026-01-01"),
            new ImportColumn("output_quantity", true, "Số sản phẩm bộ dòng làm ra, giống nhau trong một BOM", "1"),
            new ImportColumn("kind", true, "MATERIAL (vật tư) hoặc SCRAP (phế liệu thu hồi)", "MATERIAL"),
            new ImportColumn("item_code", true, "Mã vật tư hoặc phế liệu", "VT-001"),
            new ImportColumn("uom_code", true, "Mã đơn vị tính của số lượng", "KG"),
            new ImportColumn("quantity", true, "Số lượng, tối đa bốn chữ số lẻ", "4"),
            new ImportColumn("scrap_percent", false, "Tỷ lệ hao hụt phần trăm của vật tư, trống là 0", "2"),
            new ImportColumn("estimated_unit_value", false, "Giá ước tính của phế liệu, chỉ dòng SCRAP", ""));

    private static final Map<String, String> COLUMN_OF_FIELD = Map.of(
            "itemId", "item_code",
            "uomId", "uom_code",
            "quantity", "quantity",
            "scrapPercent", "scrap_percent",
            "estimatedUnitValue", "estimated_unit_value");

    private final BomService service;
    private final BomRepository boms;
    private final MasterDataApi masterData;

    BomImportTarget(BomService service, BomRepository boms, MasterDataApi masterData) {
        this.service = service;
        this.boms = boms;
        this.masterData = masterData;
    }

    private record Head(UUID product, LocalDate effectiveFrom, BigDecimal outputQuantity) {}

    private record Row(Head head, BomService.LineInput line, int rowNo) {}

    @Override
    public String kind() {
        return "BOM";
    }

    @Override
    public String displayName() {
        return "Định mức vật tư (BOM)";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    @PreAuthorize("hasAuthority('manufacturing.bom:create')")
    public void authorize() {}

    @Override
    @PreAuthorize("hasAuthority('manufacturing.bom:create')")
    public List<ImportIssue> validate(List<ImportRecord> rows) {
        Parser parser = new Parser();
        List<ImportIssue> issues = new ArrayList<>();
        Map<UUID, List<Row>> byProduct = new LinkedHashMap<>();
        for (ImportRecord record : rows) {
            ImportRowReader row = new ImportRowReader(record);
            Row parsed = parser.parse(row);
            issues.addAll(row.issues());
            if (parsed != null) {
                byProduct
                        .computeIfAbsent(parsed.head().product(), key -> new ArrayList<>())
                        .add(parsed);
            }
        }
        // Quy tắc của cả BOM (đơn vị tính, trùng dòng, cần vật tư) chỉ kiểm khi từng dòng đã đọc được, để không báo lỗi
        // dây chuyền.
        if (issues.isEmpty()) {
            for (List<Row> bom : byProduct.values()) {
                for (FieldViolation violation :
                        service.problems(bom.get(0).head().product(), content(bom))) {
                    issues.add(issue(bom, violation));
                }
            }
        }
        return issues;
    }

    @Override
    @PreAuthorize("hasAuthority('manufacturing.bom:create')")
    public void commit(List<ImportRecord> rows) {
        Parser parser = new Parser();
        Map<UUID, List<Row>> byProduct = new LinkedHashMap<>();
        for (ImportRecord record : rows) {
            Row parsed = parser.parse(new ImportRowReader(record));
            if (parsed == null) {
                throw new IllegalStateException("Dòng " + record.rowNo() + " chưa qua kiểm tra");
            }
            byProduct
                    .computeIfAbsent(parsed.head().product(), key -> new ArrayList<>())
                    .add(parsed);
        }
        for (List<Row> bom : byProduct.values()) {
            service.create(bom.get(0).head().product(), content(bom));
        }
    }

    private static BomService.Content content(List<Row> bom) {
        Head head = bom.get(0).head();
        return new BomService.Content(
                head.effectiveFrom(),
                head.outputQuantity(),
                bom.stream().map(Row::line).toList());
    }

    /** Lỗi {@code lines[i].field} thành lỗi ở đúng dòng và cột của tệp; lỗi của cả BOM nằm ở dòng đầu của nó. */
    private static ImportIssue issue(List<Row> bom, FieldViolation violation) {
        String field = violation.field();
        if (field.startsWith("lines[")) {
            int index = Integer.parseInt(field.substring("lines[".length(), field.indexOf(']')));
            String column = COLUMN_OF_FIELD.getOrDefault(field.substring(field.indexOf('.') + 1), "item_code");
            return new ImportIssue(bom.get(index).rowNo(), column, violation.message());
        }
        return new ImportIssue(bom.get(0).rowNo(), "product_code", violation.message());
    }

    /** Đọc dòng của một lần nạp; giữ phần đầu của từng BOM và bộ nhớ đệm tra mã giữa các dòng. */
    private final class Parser {

        private final CodeLookup<UUID> items = new CodeLookup<>("mặt hàng", masterData::itemIdByCode);
        private final CodeLookup<UUID> uoms = new CodeLookup<>("đơn vị tính", masterData::uomIdByCode);
        private final Map<UUID, Head> heads = new HashMap<>();
        private final Map<UUID, Integer> lineCounts = new HashMap<>();

        @Nullable
        Row parse(ImportRowReader row) {
            String productCode = row.text("product_code", 50);
            LocalDate effectiveFrom = row.date("effective_from", true);
            BigDecimal outputQuantity = row.quantity("output_quantity");
            BomLineKind kind = kind(row);
            String itemCode = row.text("item_code", 50);
            String uomCode = row.text("uom_code", 50);
            BigDecimal quantity = row.quantity("quantity");
            BigDecimal scrapPercent = row.decimal("scrap_percent", false, 4, "phải là số từ 0 đến 100");
            BigDecimal unitValue = row.decimal("estimated_unit_value", false, 4, "phải là số lớn hơn 0");
            UUID product = productCode == null ? null : items.find(productCode, row, "product_code");
            UUID item = itemCode == null ? null : items.find(itemCode, row, "item_code");
            UUID uom = uomCode == null ? null : uoms.find(uomCode, row, "uom_code");
            if (!row.ok()
                    || product == null
                    || effectiveFrom == null
                    || outputQuantity == null
                    || kind == null
                    || item == null
                    || uom == null
                    || quantity == null) {
                return null;
            }
            Head head = new Head(product, effectiveFrom, outputQuantity);
            Head first = heads.putIfAbsent(product, head);
            if (first == null) {
                if (boms.existsByItemIdAndStatus(product, VersionStatus.DRAFT)) {
                    row.issue("product_code", "mặt hàng còn một BOM nháp: đưa vào dùng hoặc xóa bản nháp trước");
                }
            } else {
                if (!first.effectiveFrom().equals(effectiveFrom)) {
                    row.issue("effective_from", "phải giống các dòng trước của cùng BOM");
                }
                if (first.outputQuantity().compareTo(outputQuantity) != 0) {
                    row.issue("output_quantity", "phải giống các dòng trước của cùng BOM");
                }
            }
            if (lineCounts.merge(product, 1, Integer::sum) > LINES_PER_BOM) {
                row.issue("product_code", "một BOM tối đa " + LINES_PER_BOM + " dòng");
            }
            return row.ok()
                    ? new Row(
                            head,
                            new BomService.LineInput(kind, item, uom, quantity, scrapPercent, unitValue),
                            row.rowNo())
                    : null;
        }

        private @Nullable BomLineKind kind(ImportRowReader row) {
            String text = row.text("kind", 20);
            if (text == null) {
                return null;
            }
            for (BomLineKind kind : BomLineKind.values()) {
                if (kind.name().equalsIgnoreCase(text)) {
                    return kind;
                }
            }
            row.issue("kind", "phải là MATERIAL hoặc SCRAP");
            return null;
        }
    }
}
