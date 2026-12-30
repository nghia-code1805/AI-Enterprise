package vn.mep.sales.internal.invoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import vn.mep.finance.internal.cash.CashKind;
import vn.mep.finance.internal.receipt.Receipt;
import vn.mep.finance.internal.receipt.ReceiptKind;
import vn.mep.finance.internal.receipt.ReceiptService;
import vn.mep.masterdata.VatCategory;
import vn.mep.sales.internal.returns.SalesReturn;
import vn.mep.sales.internal.returns.SalesReturnKind;
import vn.mep.sales.internal.returns.SalesReturnService;

/** Thao tác dùng chung của test hủy và thay thế hóa đơn bán (đợt bổ sung lát 3b, ADR 0069). */
abstract class InvoiceReplacementTestSupport extends SalesInvoicingTestSupport {

    protected static final String[] RETURNS = {"sales.return:read", "sales.return:create", "sales.return:approve"};
    protected static final String REASON = "Ghi sai đơn giá của ghế";
    protected static final LocalDate LATER = LocalDate.of(2026, 6, 20);

    @Autowired
    protected SalesReturnService returns;

    /** Doanh nghiệp có hạn mức đủ lớn cho hóa đơn trăm triệu. */
    protected Company rich(String code) {
        Company c = company(code);
        update(c, "update md.customer set credit_limit = 10000000000 where id = :id", c.customer());
        return c;
    }

    protected static String issued(String number, LocalDate day) throws Exception {
        return issued(number).replace("\"issuedOn\":\"" + DAY + "\"", "\"issuedOn\":\"" + day + "\"");
    }

    protected static String rejected() {
        return "{\"outcome\":\"FAILED\",\"error\":\"Mã số thuế người mua sai\"}";
    }

    protected void result(@Nullable UUID job, String body) throws Exception {
        postResult(Objects.requireNonNull(job), body, gateway()).andExpect(status().isNoContent());
        resultJob.run();
    }

    protected SalesInvoice rejectedInvoice(Company c, UUID deliveryLine, String quantity) throws Exception {
        SalesInvoice approved = approved(c, deliveryLine, quantity);
        result(approved.getEinvoiceJobId(), rejected());
        return load(c, approved.requireId());
    }

    protected static SalesInvoiceService.ReplacementInput correction(
            LocalDate day, UUID deliveryLine, String price, VatCategory vat) {
        return correction(day, deliveryLine, price, vat, null, null);
    }

    protected static SalesInvoiceService.ReplacementInput correction(
            LocalDate day,
            UUID deliveryLine,
            String price,
            VatCategory vat,
            @Nullable String agreementNo,
            @Nullable LocalDate agreementDate) {
        return new SalesInvoiceService.ReplacementInput(
                day,
                null,
                REASON,
                agreementNo,
                agreementDate,
                List.of(new InvoiceReplacements.LineChange(deliveryLine, new BigDecimal(price), vat)),
                null);
    }

    protected SalesInvoice replace(Company c, UUID old, SalesInvoiceService.ReplacementInput input) {
        return as(c, c.maker(), () -> invoices.replace(old, input), INVOICING);
    }

    protected void submit(Company c, UUID id) {
        as(c, c.maker(), () -> invoices.submit(id, null), INVOICING);
    }

    protected SalesInvoice cancel(Company c, UUID id) {
        return as(
                c,
                c.approver(),
                () -> invoices.cancel(id, version(invoices.get(id)), "Hóa đơn bị từ chối, lập lại hóa đơn khác"),
                INVOICING);
    }

    /** Lập, duyệt và phát hành hóa đơn thay thế; chưa hạch toán. */
    protected SalesInvoice replacementIssued(
            Company c, UUID old, SalesInvoiceService.ReplacementInput input, String number) throws Exception {
        UUID id = replace(c, old, input).requireId();
        submit(c, id);
        SalesInvoice approved = approve(c, id);
        result(approved.getEinvoiceJobId(), issued(number, Objects.requireNonNull(input.docDate())));
        return load(c, id);
    }

    protected SalesInvoice replaced(Company c, UUID old, SalesInvoiceService.ReplacementInput input, String number)
            throws Exception {
        UUID id = replacementIssued(c, old, input, number).requireId();
        processor.processBatch();
        return load(c, id);
    }

    protected UUID cash(Company c) {
        return as(
                        c,
                        c.maker(),
                        () -> cashAccounts.create("QTM", "Quỹ tiền mặt", CashKind.CASH, "111", c.org(), null, null),
                        TREASURER)
                .requireId();
    }

    /** Phiếu thu nháp chỉ đích danh một hóa đơn; {@code invoice} trống là tiền trả trước. */
    protected UUID receiptDraft(Company c, UUID cash, LocalDate day, @Nullable UUID invoice, String amount) {
        return as(
                        c,
                        c.maker(),
                        () -> receipts.create(new ReceiptService.ReceiptContent(
                                c.org(),
                                day,
                                cash,
                                ReceiptKind.CUSTOMER,
                                c.customer(),
                                null,
                                "Người nộp",
                                new BigDecimal(amount),
                                "Thu tiền hóa đơn",
                                null,
                                invoice == null
                                        ? List.of()
                                        : List.of(new ReceiptService.Allocation(
                                                "SALES_INVOICE", invoice, new BigDecimal(amount))),
                                List.of())),
                        TREASURER)
                .requireId();
    }

    protected void receiptPosted(Company c, UUID receipt) {
        as(c, c.maker(), () -> receipts.submit(receipt, null), TREASURER);
        as(c, c.approver(), () -> receipts.approve(receipt, version(receipts.get(receipt)), null, null), TREASURER);
        processor.processBatch();
    }

    protected UUID received(Company c, UUID cash, LocalDate day, @Nullable UUID invoice, String amount) {
        UUID receipt = receiptDraft(c, cash, day, invoice, amount);
        receiptPosted(c, receipt);
        return receipt;
    }

    protected void reverseReceipt(Company c, UUID receipt, LocalDate day) {
        Receipt reversal =
                as(c, c.maker(), () -> receipts.reverse(receipt, day, "Khách nộp nhầm quỹ tiền mặt"), TREASURER);
        receiptPosted(c, reversal.requireId());
    }

    /** Số còn mở của khoản 131 do một chứng từ sinh ra: Nợ dương, Có âm. */
    protected String open(Company c, UUID document) {
        return inTenant(
                c,
                () -> jdbc.sql("""
                        select coalesce(sum(case when i.side = 'DEBIT' then i.open_amount else -i.open_amount end), 0)
                        from acc.open_item i
                        where i.source_doc_id = :id and i.account_code like '131%'
                        """)
                        .param("id", document)
                        .query(BigDecimal.class)
                        .single()
                        .toBigInteger()
                        .toString());
    }

    /** Số dư 131 của sổ cái; mỗi lần đọc kiểm luôn tổng công nợ mở bằng đúng số đó. */
    protected String receivable(Company c) {
        BigDecimal ledger = ledger(c, "131", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31));
        BigDecimal items =
                inTenant(c, () -> jdbc.sql("""
                        select coalesce(sum(case when side = 'DEBIT' then open_amount else -open_amount end), 0)
                        from acc.open_item where account_code like '131%'
                        """).query(BigDecimal.class).single());
        assertThat(items).as("tổng công nợ mở bằng số dư 131").isEqualByComparingTo(ledger);
        return ledger.toBigInteger().toString();
    }

    protected BigDecimal ledger(Company c, String account, LocalDate from, LocalDate to) {
        return inTenant(
                c,
                () -> jdbc.sql("""
                        select coalesce(sum(l.debit - l.credit), 0)
                        from acc.journal_line l join acc.journal_entry e on e.id = l.journal_entry_id
                        where l.account_code like :account || '%' and e.entry_date between :from and :to
                        """)
                        .param("account", account)
                        .param("from", from)
                        .param("to", to)
                        .query(BigDecimal.class)
                        .single());
    }

    /** Dòng sổ cái của một bút toán theo loại sự kiện: SAL-INV hay SAL-INV-REV của cùng chứng từ. */
    protected List<String> entriesOf(Company c, UUID document, boolean reversal) {
        return inTenant(
                c,
                () -> jdbc.sql("""
                        select l.account_code || ' ' || (l.debit - l.credit)::bigint
                        from acc.journal_line l join acc.journal_entry e on e.id = l.journal_entry_id
                        where e.source_doc_id = :id and (e.reversal_of_id is not null) = :reversal
                        """)
                        .param("id", document)
                        .param("reversal", reversal)
                        .query(String.class)
                        .list());
    }

    /** Trạng thái các sự kiện hạch toán của một chứng từ theo mã sự kiện. */
    protected String postingEvents(Company c, UUID document) {
        TreeMap<String, String> states = new TreeMap<>();
        inTenant(c, () -> {
            jdbc.sql("select event_code, status from acc.posting_event where document_id = :id")
                    .param("id", document)
                    .query((rs, row) -> states.put(rs.getString(1), rs.getString(2)))
                    .list();
            return states;
        });
        return states.toString();
    }

    protected SalesReturn createReturn(
            Company c, SalesReturnKind kind, SalesInvoice invoice, LocalDate day, String value) {
        boolean goods = kind == SalesReturnKind.RETURN;
        BigDecimal number = new BigDecimal(value);
        return as(
                c,
                c.maker(),
                () -> returns.create(
                        kind,
                        invoice.requireId(),
                        new SalesReturnService.ReturnContent(
                                day,
                                goods ? c.warehouse() : null,
                                "Hàng lỗi",
                                List.of(new SalesReturnService.LineInput(
                                        invoice.sortedLines().getFirst().requireId(),
                                        goods ? number : null,
                                        goods ? null : number)))),
                RETURNS);
    }

    protected SalesReturn approvedReturn(
            Company c, SalesReturnKind kind, SalesInvoice invoice, LocalDate day, String value) {
        UUID id = createReturn(c, kind, invoice, day, value).requireId();
        as(c, c.maker(), () -> returns.submit(id, null), RETURNS);
        return as(c, c.approver(), () -> returns.approve(id, version(returns.get(id)), null, null), RETURNS);
    }
}
