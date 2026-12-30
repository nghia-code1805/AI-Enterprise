package vn.mep.sales.internal.quotation;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.PartnerContact;
import vn.mep.masterdata.VatCategory;
import vn.mep.platform.DocumentPrinter;
import vn.mep.platform.kernel.EntityLabel;
import vn.mep.platform.kernel.LabelDirectory;
import vn.mep.platform.kernel.PrintText;
import vn.mep.platform.kernel.PrintedDocument;
import vn.mep.platform.kernel.PrintedDocument.Column;
import vn.mep.platform.kernel.PrintedDocument.Field;
import vn.mep.platform.kernel.PrintedDocument.Signature;
import vn.mep.platform.kernel.PrintedFile;

/** Bản in báo giá gửi khách hàng (ADR 0075). Tên, địa chỉ khách hàng và mặt hàng lấy lúc in. */
@Service
class QuotationPrint {

    private final QuotationService quotations;
    private final MasterDataApi masterData;
    private final LabelDirectory labels;
    private final DocumentPrinter printer;

    QuotationPrint(
            QuotationService quotations, MasterDataApi masterData, LabelDirectory labels, DocumentPrinter printer) {
        this.quotations = quotations;
        this.masterData = masterData;
        this.labels = labels;
        this.printer = printer;
    }

    @PreAuthorize("hasAuthority('sales.quote:read')")
    @Transactional(readOnly = true)
    public PrintedFile pdf(UUID id) {
        Quotation quotation = quotations.get(id);
        PartnerContact customer =
                masterData.customerContact(quotation.getCustomerId()).orElseThrow();
        List<Field> fields = new ArrayList<>();
        fields.add(new Field("Kính gửi", customer.name()));
        if (customer.address() != null) {
            fields.add(new Field("Địa chỉ", customer.address()));
        }
        if (customer.taxCode() != null) {
            fields.add(new Field("Mã số thuế", customer.taxCode()));
        }
        fields.add(new Field("Nội dung", quotation.getDescription()));
        if (quotation.getValidUntil() != null) {
            fields.add(new Field("Báo giá có hiệu lực đến hết ngày", PrintText.day(quotation.getValidUntil())));
        }
        return printer.print(
                quotation,
                new PrintedDocument(
                        masterData.issuerOf(quotation.getOrgUnitId()),
                        List.of(),
                        "BÁO GIÁ",
                        List.of(),
                        List.of(),
                        fields,
                        table(quotation.sortedLines()),
                        List.of(
                                new Field("Tiền hàng", PrintText.number(quotation.getAmount())),
                                new Field("Thuế giá trị gia tăng", PrintText.number(quotation.getVatAmount())),
                                new Field("Tổng cộng (VND)", PrintText.number(quotation.getTotalAmount()))),
                        List.of(new Field("Số tiền bằng chữ", PrintText.dong(quotation.getTotalAmount()))),
                        List.of(
                                Signature.of("Người lập báo giá"),
                                new Signature("Đại diện bên bán", List.of("(Ký, họ tên, đóng dấu)")))));
    }

    private PrintedDocument.Table table(List<QuotationLine> lines) {
        Map<UUID, ItemInfo> items =
                masterData.items(lines.stream().map(QuotationLine::getItemId).toList());
        Map<UUID, EntityLabel> uoms =
                labels.labels("UOM", lines.stream().map(QuotationLine::getUomId).toList());
        boolean discounted =
                lines.stream().anyMatch(line -> line.getDiscountPercent().signum() > 0);
        List<Column> columns = new ArrayList<>(List.of(
                Column.number("STT", 26),
                Column.text("Mã hàng", 76),
                Column.text("Tên hàng", 0),
                Column.text("Đơn vị tính", 44),
                Column.number("Số lượng", 50),
                Column.number("Đơn giá", 64)));
        if (discounted) {
            columns.add(Column.number("Chiết khấu %", 42));
        }
        columns.add(Column.number("Thuế %", 34));
        columns.add(Column.number("Thành tiền", 72));
        List<List<String>> rows = new ArrayList<>();
        for (QuotationLine line : lines) {
            ItemInfo item = items.get(line.getItemId());
            EntityLabel uom = uoms.get(line.getUomId());
            List<String> row = new ArrayList<>(List.of(
                    String.valueOf(line.getLineNo()),
                    item == null ? "" : item.code(),
                    item == null ? "" : item.name(),
                    uom == null ? "" : uom.name(),
                    PrintText.number(line.getQuantity()),
                    PrintText.number(line.getUnitPrice())));
            if (discounted) {
                row.add(PrintText.number(line.getDiscountPercent()));
            }
            row.add(vat(line.getVatCategory(), line.getVatRate()));
            row.add(PrintText.number(line.getAmount()));
            rows.add(row);
        }
        return new PrintedDocument.Table(columns, rows, null);
    }

    private static String vat(VatCategory category, BigDecimal rate) {
        return category.legalParamKey() == null ? "Không" : PrintText.number(rate);
    }
}
