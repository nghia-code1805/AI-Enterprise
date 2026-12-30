package vn.mep.inventory.internal.movement;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.inventory.MoveDirection;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.StockPartnerType;
import vn.mep.inventory.internal.CostVisibility;
import vn.mep.inventory.internal.InventoryErrorCode;
import vn.mep.inventory.internal.stock.Lot;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.PartnerContact;
import vn.mep.masterdata.WarehouseInfo;
import vn.mep.platform.DocumentPrinter;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.EntityLabel;
import vn.mep.platform.kernel.LabelDirectory;
import vn.mep.platform.kernel.PrintText;
import vn.mep.platform.kernel.PrintedDocument;
import vn.mep.platform.kernel.PrintedDocument.Column;
import vn.mep.platform.kernel.PrintedDocument.Field;
import vn.mep.platform.kernel.PrintedDocument.Signature;
import vn.mep.platform.kernel.PrintedFile;

/**
 * Bản in phiếu kho (ADR 0075): phiếu nhập theo bố cục mẫu 01-VT, phiếu xuất theo mẫu 02-VT của Thông tư 99, phiếu chuyển kho, và biên bản giao
 * hàng lập từ phiếu xuất bán. Kho không biết tài khoản nên dòng Nợ, Có để trống cho kế toán ghi tay.
 */
@Service
class StockMovePrint {

    /** Dạng bản in. */
    public enum StockMoveForm {
        /** Phiếu kho theo loại của nó. */
        VOUCHER,
        /** Biên bản giao hàng cho khách, không có giá; chỉ phiếu xuất bán. */
        DELIVERY_NOTE
    }

    private static final String CIRCULAR =
            "(Kèm theo Thông tư số 99/2025/TT-BTC ngày 27 tháng 10 năm 2025 của Bộ trưởng Bộ Tài chính)";
    private static final String QUANTITY = "Số lượng";

    private static final Map<String, String> SOURCES = Map.of(
            "PURCHASE_ORDER", "đơn mua",
            "SALES_ORDER", "đơn bán",
            "SALES_RETURN", "chứng từ hàng trả lại",
            "PRODUCTION_ORDER", "lệnh sản xuất");

    private final StockMoveService moves;
    private final MasterDataApi masterData;
    private final LabelDirectory labels;
    private final DocumentPrinter printer;

    StockMovePrint(StockMoveService moves, MasterDataApi masterData, LabelDirectory labels, DocumentPrinter printer) {
        this.moves = moves;
        this.masterData = masterData;
        this.labels = labels;
        this.printer = printer;
    }

    /** @throws BusinessException {@code STOCK_MOVE_INVALID} khi xin biên bản giao hàng của phiếu không phải phiếu xuất bán */
    @PreAuthorize("hasAuthority('inventory.stock-move:read')")
    @Transactional(readOnly = true)
    public PrintedFile pdf(UUID id, StockMoveForm form) {
        StockMove move = moves.get(id);
        if (form == StockMoveForm.DELIVERY_NOTE) {
            if (move.getMoveType() != MoveType.SALES || move.isReversal()) {
                throw new BusinessException(
                        InventoryErrorCode.STOCK_MOVE_INVALID, "Chỉ phiếu xuất bán mới in được biên bản giao hàng.");
            }
            return printer.print(move, deliveryNote(move)).prefixed("giao-hang_");
        }
        return printer.print(move, voucher(move));
    }

    private PrintedDocument deliveryNote(StockMove move) {
        PartnerContact customer = partner(move);
        List<Field> fields = new ArrayList<>();
        fields.add(new Field("Bên nhận", customer == null ? null : customer.name()));
        fields.add(new Field("Địa chỉ", customer == null ? null : customer.address()));
        String source = source(move);
        if (source != null) {
            fields.add(new Field("Giao theo", source));
        }
        fields.add(new Field("Giao từ kho", warehouse(move.getWarehouseId())));
        Rows rows = rows(move);
        List<List<String>> cells = new ArrayList<>();
        for (StockMoveLine line : move.sortedLines()) {
            cells.add(List.of(
                    String.valueOf(line.getLineNo()),
                    rows.itemCode(line),
                    rows.description(line, false),
                    rows.uom(line),
                    PrintText.number(line.getQuantity()),
                    ""));
        }
        return new PrintedDocument(
                masterData.issuerOf(move.getOrgUnitId()),
                List.of(),
                "BIÊN BẢN GIAO HÀNG",
                List.of(),
                List.of(),
                fields,
                new PrintedDocument.Table(
                        List.of(
                                Column.number("STT", 26),
                                Column.text("Mã hàng", 80),
                                Column.text("Tên hàng", 0),
                                Column.text("Đơn vị tính", 50),
                                Column.number("Số lượng", 60),
                                Column.text("Ghi chú", 100)),
                        cells,
                        null),
                List.of(),
                List.of(new Field("Ý kiến của bên nhận", null)),
                List.of(
                        Signature.of("Người lập phiếu"),
                        Signature.of("Thủ kho"),
                        Signature.of("Người giao hàng"),
                        Signature.of("Người nhận hàng")));
    }

    private PrintedDocument voucher(StockMove move) {
        MoveDirection direction = move.direction();
        List<String> subtitles = new ArrayList<>();
        UUID original = move.getReversalOfId();
        if (original != null) {
            subtitles.add("Phiếu đảo của " + documentNo(original));
        }
        boolean cost = CostVisibility.canSeeCost();
        BigDecimal total = total(move);
        List<Field> remarks = new ArrayList<>();
        if (cost) {
            remarks.add(new Field("Tổng số tiền (viết bằng chữ)", total == null ? null : PrintText.dong(total)));
        }
        remarks.add(new Field("Số chứng từ gốc kèm theo", null));
        return new PrintedDocument(
                masterData.issuerOf(move.getOrgUnitId()),
                switch (direction) {
                    case RECEIPT -> List.of("Mẫu số: 01 - VT", CIRCULAR);
                    case ISSUE -> List.of("Mẫu số: 02 - VT", CIRCULAR);
                    case TRANSFER -> List.of();
                },
                switch (direction) {
                    case RECEIPT -> "PHIẾU NHẬP KHO";
                    case ISSUE -> "PHIẾU XUẤT KHO";
                    case TRANSFER -> "PHIẾU CHUYỂN KHO";
                },
                subtitles,
                direction == MoveDirection.TRANSFER
                        ? List.of()
                        : List.of("Nợ: ........................", "Có: ........................"),
                fields(move),
                table(move, cost, total),
                List.of(),
                remarks,
                signatures(direction));
    }

    private List<Field> fields(StockMove move) {
        PartnerContact partner = partner(move);
        String source = source(move);
        String reason = Objects.requireNonNullElse(move.documentSummary(), "");
        UUID to = move.getToWarehouseId();
        return switch (move.direction()) {
            case RECEIPT -> {
                String origin = source == null ? reason : source;
                yield List.of(
                        new Field("Họ và tên người giao", null),
                        new Field("Theo", partner == null ? origin : origin + ", của " + partner.name()),
                        new Field("Nhập tại kho", warehouse(move.getWarehouseId())));
            }
            case ISSUE ->
                List.of(
                        new Field("Họ và tên người nhận hàng", null),
                        new Field("Địa chỉ (bộ phận)", receiver(move, partner)),
                        new Field(
                                "Lý do xuất kho",
                                source == null || reason.contains(documentNo(move.getSourceDocId()))
                                        ? reason
                                        : (reason + " (theo " + source + ")").strip()),
                        new Field("Xuất tại kho", warehouse(move.getWarehouseId())));
            case TRANSFER ->
                List.of(
                        new Field("Lý do", reason),
                        new Field("Xuất tại kho", warehouse(move.getWarehouseId())),
                        new Field("Nhập tại kho", to == null ? null : warehouse(to)));
        };
    }

    /** Nơi nhận: đối tác, hoặc các bộ phận chịu chi phí của phiếu xuất dùng chung. */
    private @Nullable String receiver(StockMove move, @Nullable PartnerContact partner) {
        if (partner != null) {
            return partner.address() == null ? partner.name() : partner.name() + ", " + partner.address();
        }
        List<UUID> units = move.sortedLines().stream()
                .map(StockMoveLine::getOverhead)
                .filter(Objects::nonNull)
                .map(OverheadUse::orgUnitId)
                .distinct()
                .toList();
        return units.isEmpty()
                ? null
                : labels.labels("ORG_UNIT", units).values().stream()
                        .map(EntityLabel::name)
                        .sorted()
                        .collect(Collectors.joining(", "));
    }

    /**
     * Cột số lượng thứ hai (thực nhập, thực xuất) để trống khi phiếu chưa ghi sổ: thủ kho cầm bản in đi kiểm hàng rồi ghi tay. Phiếu nhập mua
     * có hàng không đạt thì "theo chứng từ" là cả phần không đạt.
     */
    private PrintedDocument.Table table(StockMove move, boolean cost, @Nullable BigDecimal total) {
        boolean receipt = move.direction() == MoveDirection.RECEIPT;
        List<Column> columns = new ArrayList<>(List.of(
                Column.number("STT", 26).marked("A"),
                Column.text("Tên, nhãn hiệu, quy cách, phẩm chất vật tư, dụng cụ, sản phẩm, hàng hóa", 0)
                        .marked("B"),
                Column.text("Mã số", 72).marked("C"),
                Column.text("Đơn vị tính", 42).marked("D"),
                Column.number(receipt ? "Theo chứng từ" : "Yêu cầu", 52)
                        .under(QUANTITY)
                        .marked("1"),
                Column.number(receipt ? "Thực nhập" : "Thực xuất", 52)
                        .under(QUANTITY)
                        .marked("2")));
        if (cost) {
            columns.add(Column.number("Đơn giá", 62).marked("3"));
            columns.add(Column.number("Thành tiền", 72).marked("4"));
        }
        boolean posted = move.getStatus() == DocumentStatus.POSTED;
        Rows rows = rows(move);
        List<List<String>> cells = new ArrayList<>();
        for (StockMoveLine line : move.sortedLines()) {
            BigDecimal rejected = Objects.requireNonNullElse(line.getRejectedQuantity(), BigDecimal.ZERO);
            List<String> row = new ArrayList<>(List.of(
                    String.valueOf(line.getLineNo()),
                    rows.description(line, true),
                    rows.itemCode(line),
                    rows.uom(line),
                    PrintText.number(line.getQuantity().add(rejected)),
                    posted ? PrintText.number(line.getQuantity()) : ""));
            if (cost) {
                row.add(number(line.getUnitCost()));
                row.add(number(line.getAmount()));
            }
            cells.add(row);
        }
        return new PrintedDocument.Table(
                columns, cells, cost ? List.of("", "Cộng", "x", "x", "x", "x", "x", number(total)) : null);
    }

    private static List<Signature> signatures(MoveDirection direction) {
        Signature author = Signature.of("Người lập phiếu");
        Signature keeper = Signature.of("Thủ kho");
        Signature chief = new Signature("Kế toán trưởng", List.of("(Hoặc bộ phận có", "nhu cầu nhập)", "(Ký, họ tên)"));
        return switch (direction) {
            case RECEIPT -> List.of(author, Signature.of("Người giao hàng"), keeper, chief);
            case ISSUE -> List.of(author, Signature.of("Người nhận hàng"), keeper, chief, Signature.of("Giám đốc"));
            case TRANSFER ->
                List.of(
                        author,
                        Signature.of("Thủ kho xuất"),
                        Signature.of("Người vận chuyển"),
                        Signature.of("Thủ kho nhập"));
        };
    }

    private static String number(@Nullable BigDecimal value) {
        return value == null ? "" : PrintText.number(value);
    }

    /** Tổng giá trị; phiếu xuất chưa ghi sổ thì chưa có giá nên trống. */
    private static @Nullable BigDecimal total(StockMove move) {
        BigDecimal total = BigDecimal.ZERO;
        for (StockMoveLine line : move.sortedLines()) {
            BigDecimal amount = line.getAmount();
            if (amount == null) {
                return null;
            }
            total = total.add(amount);
        }
        return total;
    }

    private @Nullable PartnerContact partner(StockMove move) {
        UUID partnerId = move.getPartnerId();
        if (partnerId == null) {
            return null;
        }
        return (move.getPartnerType() == StockPartnerType.CUSTOMER
                        ? masterData.customerContact(partnerId)
                        : masterData.supplierContact(partnerId))
                .orElse(null);
    }

    /** "đơn mua số DMH-2026-000012"; phiếu không có nguồn, hoặc nguồn không phải chứng từ, thì trống. */
    private @Nullable String source(StockMove move) {
        UUID sourceId = move.getSourceDocId();
        String type = move.getSourceDocType();
        String name = type == null ? null : SOURCES.get(type);
        String docNo = documentNo(sourceId);
        return name == null || docNo.isEmpty() ? null : name + " số " + docNo;
    }

    private String documentNo(@Nullable UUID documentId) {
        if (documentId == null) {
            return "";
        }
        EntityLabel label = labels.labels("DOCUMENT", List.of(documentId)).get(documentId);
        return label == null ? "" : Objects.requireNonNullElse(label.code(), "");
    }

    /** Tên kho kèm địa chỉ của đơn vị giữ kho. */
    private String warehouse(UUID warehouseId) {
        EntityLabel label = Objects.requireNonNull(
                labels.labels("WAREHOUSE", List.of(warehouseId)).get(warehouseId), "warehouse");
        String address = masterData.warehouses(List.of(warehouseId)).values().stream()
                .map(WarehouseInfo::orgUnitId)
                .flatMap(unit -> masterData.addressOf(unit).stream())
                .collect(Collectors.joining());
        return address.isEmpty() ? label.name() : label.name() + ". Địa điểm: " + address;
    }

    private Rows rows(StockMove move) {
        List<StockMoveLine> lines = move.sortedLines();
        return new Rows(
                masterData.items(lines.stream().map(StockMoveLine::getItemId).toList()),
                labels.labels("UOM", lines.stream().map(StockMoveLine::getUomId).toList()),
                labels.labels(
                        "LOCATION",
                        lines.stream()
                                .map(StockMoveLine::getLocationId)
                                .filter(Objects::nonNull)
                                .toList()),
                moves.lotsOf(move));
    }

    /** Chữ của các ô, đã tra tên một lần cho cả phiếu. */
    private record Rows(
            Map<UUID, ItemInfo> items,
            Map<UUID, EntityLabel> uoms,
            Map<UUID, EntityLabel> places,
            Map<UUID, Lot> lots) {

        String itemCode(StockMoveLine line) {
            ItemInfo item = items.get(line.getItemId());
            return item == null ? "" : item.code();
        }

        String uom(StockMoveLine line) {
            EntityLabel uom = uoms.get(line.getUomId());
            return uom == null ? "" : uom.name();
        }

        /** @param internal thêm ô để hàng và số không đạt, chỉ cho bản dùng trong doanh nghiệp */
        String description(StockMoveLine line, boolean internal) {
            ItemInfo item = items.get(line.getItemId());
            List<String> parts = new ArrayList<>();
            parts.add(item == null ? "" : item.name());
            Lot lot = line.getLotId() == null ? null : lots.get(line.getLotId());
            if (lot != null) {
                parts.add("lô " + lot.getLotNo());
                if (lot.getExpiryDate() != null) {
                    parts.add("hạn dùng " + PrintText.day(lot.getExpiryDate()));
                }
            }
            if (internal) {
                EntityLabel place = line.getLocationId() == null ? null : places.get(line.getLocationId());
                if (place != null) {
                    parts.add("ô " + place.code());
                }
                BigDecimal rejected = line.getRejectedQuantity();
                if (rejected != null && rejected.signum() > 0) {
                    parts.add("không đạt " + PrintText.number(rejected));
                }
            }
            return String.join("; ", parts);
        }
    }
}
