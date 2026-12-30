package vn.mep.purchasing.internal.order;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.PartnerContact;
import vn.mep.masterdata.VatCategory;
import vn.mep.masterdata.WarehouseInfo;
import vn.mep.platform.DocumentPrinter;
import vn.mep.platform.kernel.EntityLabel;
import vn.mep.platform.kernel.LabelDirectory;
import vn.mep.platform.kernel.PrintText;
import vn.mep.platform.kernel.PrintedDocument;
import vn.mep.platform.kernel.PrintedDocument.Column;
import vn.mep.platform.kernel.PrintedDocument.Field;
import vn.mep.platform.kernel.PrintedDocument.Signature;
import vn.mep.platform.kernel.PrintedFile;
import vn.mep.purchasing.internal.PriceVisibility;

/** Bản in đơn mua gửi nhà cung cấp (ADR 0075). Người in không được xem giá mua thì bản in không có cột giá và phần cộng. */
@Service
class PurchaseOrderPrint {

    private final PurchaseOrderService orders;
    private final MasterDataApi masterData;
    private final LabelDirectory labels;
    private final DocumentPrinter printer;

    PurchaseOrderPrint(
            PurchaseOrderService orders, MasterDataApi masterData, LabelDirectory labels, DocumentPrinter printer) {
        this.orders = orders;
        this.masterData = masterData;
        this.labels = labels;
        this.printer = printer;
    }

    @PreAuthorize("hasAuthority('purchasing.order:read')")
    @Transactional(readOnly = true)
    public PrintedFile pdf(UUID id) {
        PurchaseOrder order = orders.get(id);
        boolean price = PriceVisibility.visible();
        PartnerContact supplier =
                masterData.supplierContact(order.getSupplierId()).orElseThrow();
        List<Field> fields = new ArrayList<>();
        fields.add(new Field("Nhà cung cấp", supplier.name()));
        if (supplier.address() != null) {
            fields.add(new Field("Địa chỉ", supplier.address()));
        }
        if (supplier.taxCode() != null) {
            fields.add(new Field("Mã số thuế", supplier.taxCode()));
        }
        fields.add(new Field("Giao hàng tới", place(order.getWarehouseId())));
        fields.add(new Field("Nội dung", order.getDescription()));
        List<Field> totals = price
                ? List.of(
                        new Field("Tiền hàng", PrintText.number(order.getAmount())),
                        new Field("Thuế giá trị gia tăng", PrintText.number(order.getVatAmount())),
                        new Field("Tổng cộng (VND)", PrintText.number(order.getTotalAmount())))
                : List.of();
        List<Field> remarks =
                price ? List.of(new Field("Số tiền bằng chữ", PrintText.dong(order.getTotalAmount()))) : List.of();
        return printer.print(
                order,
                new PrintedDocument(
                        masterData.issuerOf(order.getOrgUnitId()),
                        List.of(),
                        "ĐƠN MUA HÀNG",
                        order.isClosed() ? List.of("Đơn đã đóng, không nhận thêm hàng") : List.of(),
                        List.of(),
                        fields,
                        table(order.sortedLines(), price),
                        totals,
                        remarks,
                        List.of(
                                Signature.of("Người lập đơn"),
                                new Signature("Đại diện bên mua", List.of("(Ký, họ tên, đóng dấu)")),
                                new Signature("Nhà cung cấp xác nhận", List.of("(Ký, họ tên, đóng dấu)")))));
    }

    private String place(UUID warehouseId) {
        EntityLabel warehouse = Objects.requireNonNull(
                labels.labels("WAREHOUSE", List.of(warehouseId)).get(warehouseId), "warehouse");
        String address = masterData.warehouses(List.of(warehouseId)).values().stream()
                .map(WarehouseInfo::orgUnitId)
                .flatMap(unit -> masterData.addressOf(unit).stream())
                .collect(Collectors.joining());
        return address.isEmpty() ? warehouse.name() : warehouse.name() + ", " + address;
    }

    private PrintedDocument.Table table(List<PurchaseOrderLine> lines, boolean price) {
        Map<UUID, ItemInfo> items = masterData.items(
                lines.stream().map(PurchaseOrderLine::getItemId).toList());
        Map<UUID, EntityLabel> uoms = labels.labels(
                "UOM", lines.stream().map(PurchaseOrderLine::getUomId).toList());
        boolean discounted = price
                && lines.stream().anyMatch(line -> line.getDiscountAmount().signum() > 0);
        boolean dated = lines.stream().anyMatch(line -> line.getExpectedDate() != null);
        List<Column> columns = new ArrayList<>(List.of(
                Column.number("STT", 26),
                Column.text("Mã hàng", 66),
                Column.text("Tên hàng", 0),
                Column.text("Đơn vị tính", 40),
                Column.number("Số lượng", 48)));
        if (price) {
            columns.add(Column.number("Đơn giá", 60));
            if (discounted) {
                columns.add(Column.number("Chiết khấu", 54));
            }
            columns.add(Column.number("Thuế %", 32));
            columns.add(Column.number("Thành tiền", 68));
        }
        if (dated) {
            columns.add(Column.text("Hẹn giao", 54));
        }
        List<List<String>> rows = new ArrayList<>();
        for (PurchaseOrderLine line : lines) {
            ItemInfo item = items.get(line.getItemId());
            EntityLabel uom = uoms.get(line.getUomId());
            List<String> row = new ArrayList<>(List.of(
                    String.valueOf(line.getLineNo()),
                    item == null ? "" : item.code(),
                    item == null ? "" : item.name(),
                    uom == null ? "" : uom.name(),
                    PrintText.number(line.getQuantity())));
            if (price) {
                row.add(PrintText.number(line.getUnitPrice()));
                if (discounted) {
                    row.add(PrintText.number(line.getDiscountAmount()));
                }
                row.add(vat(line.getVatCategory(), line.getVatRate()));
                row.add(PrintText.number(line.getAmount()));
            }
            if (dated) {
                row.add(line.getExpectedDate() == null ? "" : PrintText.day(line.getExpectedDate()));
            }
            rows.add(row);
        }
        return new PrintedDocument.Table(columns, rows, null);
    }

    private static String vat(VatCategory category, BigDecimal rate) {
        return category.legalParamKey() == null ? "Không" : PrintText.number(rate);
    }
}
