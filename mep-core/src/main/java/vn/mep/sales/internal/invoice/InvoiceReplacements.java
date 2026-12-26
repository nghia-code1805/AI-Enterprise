package vn.mep.sales.internal.invoice;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.contracts.integration.EInvoiceIssueRequest;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.VatCategory;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.sales.SalesInvoiceReplacementCheck;
import vn.mep.sales.internal.SalesErrorCode;

/**
 * Luật của hóa đơn thay thế (ADR 0069, thiết kế bổ sung lát 3 mục 7): hóa đơn cũ nào thay được, nội dung nào sửa được, thiếu gì thì chưa
 * trình được. Mọi hàm chạy trong transaction của {@link SalesInvoiceService}.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class InvoiceReplacements {

    private final SalesInvoiceRepository invoices;
    private final EInvoiceParties parties;
    private final MasterDataApi masterData;
    private final IncomeLines incomeLines;
    private final List<SalesInvoiceReplacementCheck> checks;
    private final JdbcClient jdbc;

    InvoiceReplacements(
            SalesInvoiceRepository invoices,
            EInvoiceParties parties,
            MasterDataApi masterData,
            IncomeLines incomeLines,
            List<SalesInvoiceReplacementCheck> checks,
            JdbcClient jdbc) {
        this.invoices = invoices;
        this.parties = parties;
        this.masterData = masterData;
        this.incomeLines = incomeLines;
        this.checks = List.copyOf(checks);
        this.jdbc = jdbc;
    }

    /** Đơn giá và loại thuế đúng của một dòng; dòng không nêu thì giữ như hóa đơn cũ. */
    public record LineChange(UUID deliveryLineId, BigDecimal unitPrice, VatCategory vatCategory) {

        public LineChange {
            Objects.requireNonNull(deliveryLineId, "deliveryLineId");
            Objects.requireNonNull(unitPrice, "unitPrice");
            Objects.requireNonNull(vatCategory, "vatCategory");
        }
    }

    /** Phần đầu người lập nhập; {@code description} trống thì giữ như hóa đơn cũ, {@code incomeLines} thay cả bộ dòng ghi tay. */
    public record Content(
            LocalDate docDate,
            @Nullable String description,
            String reason,
            @Nullable String agreementNo,
            @Nullable LocalDate agreementDate,
            List<LineChange> lines,
            @Nullable List<IncomeLines.Input> incomeLines) {

        public Content {
            Objects.requireNonNull(docDate, "docDate");
            Objects.requireNonNull(reason, "reason");
            lines = List.copyOf(lines);
            incomeLines = incomeLines == null ? null : List.copyOf(incomeLines);
        }
    }

    /**
     * Hóa đơn cũ còn thay thế được; nêu mọi lý do một lần.
     *
     * @param self hóa đơn thay thế đang xét; trống lúc lập
     * @throws BusinessException {@code NOT_REPLACEABLE}
     */
    void requireReplaceable(SalesInvoice old, @Nullable UUID self) {
        UUID id = old.requireId();
        List<String> problems = new ArrayList<>();
        if (old.getStatus() != DocumentStatus.POSTED) {
            problems.add("Hóa đơn chưa phát hành và ghi sổ.");
        }
        invoices.findReplacementOf(id)
                .filter(other -> !other.requireId().equals(self))
                .ifPresent(other -> problems.add("Hóa đơn đã có hóa đơn thay thế " + nameOf(other.getDocNo()) + "."));
        jdbc.sql("select coalesce(doc_no, '') from sal.sales_return where invoice_id = :id and cancelled_at is null"
                        + " order by created_at limit 1")
                .param("id", id)
                .query(String.class)
                .optional()
                .ifPresent(docNo -> problems.add("Hóa đơn đã có chứng từ trả lại, giảm giá " + nameOf(docNo) + "."));
        for (SalesInvoiceReplacementCheck check : checks) {
            problems.addAll(check.problemsOf(id));
        }
        if (!problems.isEmpty()) {
            throw new BusinessException(
                    SalesErrorCode.NOT_REPLACEABLE,
                    String.join(" ", problems),
                    problems.stream()
                            .map(problem -> new FieldViolation("replacesId", problem))
                            .toList());
        }
    }

    /**
     * Dòng của hóa đơn thay thế. Hóa đơn bán hàng: mọi dòng của hóa đơn cũ, cùng lần giao và số lượng. Hóa đơn thu nhập khác: bộ dòng mới,
     * hoặc như cũ khi không nêu. Thuế suất tra lại theo loại thuế ở ngày của hóa đơn đầu tiên.
     *
     * @throws BusinessException {@code INVOICE_INVALID}
     */
    SalesInvoice.Body body(SalesInvoice old, Content content) {
        List<FieldViolation> violations = new ArrayList<>();
        LocalDate issued = Objects.requireNonNull(old.getEinvoiceDate(), "einvoiceDate");
        if (content.docDate().isBefore(issued)) {
            violations.add(new FieldViolation("docDate", "Không trước ngày hóa đơn cũ " + issued + "."));
        }
        boolean goods = old.getKind() == InvoiceKind.GOODS;
        List<IncomeLines.Input> income = content.incomeLines();
        if (goods && income != null) {
            violations.add(new FieldViolation("incomeLines", "Hóa đơn bán hàng không có dòng ghi tay."));
        }
        if (!goods && !content.lines().isEmpty()) {
            violations.add(new FieldViolation("lines", "Hóa đơn thu nhập khác không có dòng giao hàng."));
        }
        if (!goods) {
            if (!violations.isEmpty()) {
                throw invalid(violations);
            }
            return SalesInvoice.Body.income(incomeLines.build(
                    income == null
                            ? old.sortedIncomeLines().stream()
                                    .map(IncomeLines.Input::of)
                                    .toList()
                            : income,
                    taxDateOf(old)));
        }
        Map<UUID, LineChange> changes = new HashMap<>();
        for (int i = 0; i < content.lines().size(); i++) {
            LineChange change = content.lines().get(i);
            String path = "lines[" + i + "].";
            boolean known = old.sortedLines().stream()
                    .anyMatch(line -> line.getDeliveryLineId().equals(change.deliveryLineId()));
            if (!known || changes.put(change.deliveryLineId(), change) != null) {
                violations.add(new FieldViolation(
                        path + "deliveryLineId", "Không phải dòng của hóa đơn cũ, hoặc đã có ở dòng khác."));
            }
            if (change.unitPrice().signum() < 0
                    || change.unitPrice().stripTrailingZeros().scale() > Amounts.UNIT_PRICE_SCALE) {
                violations.add(new FieldViolation(path + "unitPrice", "Đơn giá không âm, tối đa bốn chữ số lẻ."));
            }
        }
        if (!violations.isEmpty()) {
            throw invalid(violations);
        }
        LocalDate taxDate = taxDateOf(old);
        List<SalesInvoiceLine.Content> lines = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (SalesInvoiceLine line : old.sortedLines()) {
            LineChange change = changes.get(line.getDeliveryLineId());
            BigDecimal price = change == null ? line.getUnitPrice() : Amounts.unitPrice(change.unitPrice());
            VatCategory category = change == null ? line.getVatCategory() : change.vatCategory();
            // Đơn giá không đổi thì giữ đúng thành tiền cũ: nó chia từ thành tiền của đơn bán chứ không nhân từ đơn giá
            // đã
            // làm tròn.
            BigDecimal amount = price.compareTo(line.getUnitPrice()) == 0
                    ? line.getAmount()
                    : Amounts.lineAmount(line.getQuantity(), price);
            BigDecimal rate = masterData.vatRate(category, taxDate);
            BigDecimal vat = Amounts.vndPercentOf(amount, rate);
            total = total.add(amount).add(vat);
            lines.add(new SalesInvoiceLine.Content(
                    line.getDeliveryLineId(),
                    line.getSalesOrderLineId(),
                    line.getItemId(),
                    line.getQuantity(),
                    price,
                    amount,
                    category,
                    rate,
                    vat));
        }
        if (total.signum() == 0) {
            throw invalid(List.of(new FieldViolation(
                    "lines",
                    "Tổng thanh toán của hóa đơn phải lớn hơn 0. Hủy bỏ hết giá trị"
                            + " thì lập chứng từ trả lại hoặc giảm giá.")));
        }
        return SalesInvoice.Body.goods(lines);
    }

    static LocalDate taxDateOf(SalesInvoice old) {
        LocalDate first = old.getTaxDate();
        return first == null ? old.getDocDate() : first;
    }

    /**
     * Hóa đơn thay thế đủ điều kiện để trình và duyệt: có văn bản thỏa thuận khi người mua có mã số thuế, và có ít nhất một chỗ khác hóa đơn
     * cũ mà Thông tư 91/2026 Điều 10 cho lập lại.
     *
     * @throws BusinessException {@code INVOICE_INVALID}
     */
    void requireComplete(SalesInvoice invoice, SalesInvoice old) {
        EInvoiceIssueRequest.Party before = parties.buyerOf(old);
        EInvoiceIssueRequest.Party now = parties.buyer(invoice.getCustomerId());
        List<FieldViolation> violations = new ArrayList<>();
        LocalDate agreed = invoice.getAgreementDate();
        if (invoice.getAgreementNo() == null || agreed == null) {
            if (before.taxCode() != null || now.taxCode() != null) {
                violations.add(new FieldViolation(
                        "agreementNo",
                        "Người mua có mã số thuế: nhập số và ngày văn bản thỏa thuận đã ký với người mua."));
            }
        } else if (agreed.isAfter(invoice.getDocDate())) {
            violations.add(new FieldViolation("agreementDate", "Văn bản thỏa thuận phải có trước hóa đơn thay thế."));
        }
        if (Objects.equals(before.taxCode(), now.taxCode()) && !linesDiffer(invoice, old)) {
            violations.add(new FieldViolation(
                    "lines",
                    "Hóa đơn thay thế không khác hóa đơn cũ về mã số thuế, nội dung dòng, đơn giá hay thuế suất. Chỉ sai tên, địa chỉ người"
                            + " mua thì thông báo cho người mua và cơ quan thuế, không lập lại hóa đơn."));
        }
        if (!violations.isEmpty()) {
            throw invalid(violations);
        }
    }

    private static boolean linesDiffer(SalesInvoice invoice, SalesInvoice old) {
        if (old.getKind() == InvoiceKind.OTHER_INCOME) {
            List<InvoiceIncomeLine> now = invoice.sortedIncomeLines();
            List<InvoiceIncomeLine> before = old.sortedIncomeLines();
            return now.size() != before.size()
                    || IntStream.range(0, now.size()).anyMatch(i -> now.get(i).printedDifferently(before.get(i)));
        }
        Map<UUID, SalesInvoiceLine> before = new HashMap<>();
        old.sortedLines().forEach(line -> before.put(line.getDeliveryLineId(), line));
        return invoice.sortedLines().stream().anyMatch(line -> {
            SalesInvoiceLine same = Objects.requireNonNull(before.get(line.getDeliveryLineId()), "line");
            return line.getUnitPrice().compareTo(same.getUnitPrice()) != 0
                    || line.getVatCategory() != same.getVatCategory()
                    || line.getVatRate().compareTo(same.getVatRate()) != 0;
        });
    }

    private static String nameOf(@Nullable String docNo) {
        return docNo == null || docNo.isEmpty() ? "(chưa có số)" : docNo;
    }

    private static BusinessException invalid(List<FieldViolation> violations) {
        return new BusinessException(
                SalesErrorCode.INVOICE_INVALID, "Hóa đơn thay thế không hợp lệ.", List.copyOf(violations));
    }
}
