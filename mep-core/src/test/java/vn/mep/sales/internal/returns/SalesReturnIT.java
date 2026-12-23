package vn.mep.sales.internal.returns;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import vn.mep.inventory.internal.movement.StockMove;
import vn.mep.inventory.internal.movement.StockMoveService;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.sales.internal.SalesErrorCode;
import vn.mep.sales.internal.invoice.EInvoiceStatus;
import vn.mep.sales.internal.invoice.SalesInvoice;
import vn.mep.sales.internal.invoice.SalesInvoicingTestSupport;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.StubIntegrationGateway;
import vn.mep.testsupport.TestPrincipals;

/**
 * Hàng bán bị trả lại và giảm giá (GĐ 2 lát 5, thiết kế GĐ 2 mục 6.6, ADR 0048 và 0049) trên PostgreSQL thật, gateway giả: hóa đơn điều
 * chỉnh rồi SAL-RET đóng hóa đơn gốc, hàng về kho theo giá vốn lần giao gốc (SAL-RET-GR, đảo được), không trả hay giảm vượt phần còn lại
 * của hóa đơn kể cả khi duyệt đồng thời.
 */
@MepWorkerIntegrationTest
class SalesReturnIT extends SalesInvoicingTestSupport {

    private static final String[] RETURNS = {"sales.return:read", "sales.return:create", "sales.return:approve"};

    @Autowired
    SalesReturnService returns;

    @Test
    void returnedGoodsReduceRevenueAndTheReceivableAndComeBackAtTheOriginalCost() throws Exception {
        Company c = company("TL1");
        SalesInvoice invoice = posted(c, delivered(c, "10", "100000").line(), "4", "00000001");
        UUID line = invoice.sortedLines().getFirst().requireId();

        SalesReturn draft = create(c, SalesReturnKind.RETURN, invoice.requireId(), line, "1");
        assertThat(draft.getTotalAmount()).as("100.000 + 10% thuế").isEqualByComparingTo("110000");
        UUID id = draft.requireId();
        assertThatThrownBy(() -> receiveGoods(c, id, null))
                .as("chưa duyệt thì chưa nhận hàng")
                .satisfies(e -> assertCode(e, SalesErrorCode.RETURN_NOT_OPEN));
        SalesReturn approved = approveReturn(c, submit(c, id));
        assertThat(approved.getDocNo()).isEqualTo("TL-2026-000001");
        assertThat(approved.getStatus()).isEqualTo(DocumentStatus.APPROVED);

        // Hàng về trước khi hóa đơn điều chỉnh phát hành: nhập theo giá vốn lần giao gốc (100 một cái).
        StockMove receipt = receiveGoods(c, id, "1");
        processor.processBatch();
        assertThat(entries(c, "STOCK_RECEIPT", receipt.requireId())).containsExactlyInAnyOrder("156 100", "632 -100");
        assertThatThrownBy(() -> receiveGoods(c, id, "1")).as("đã về đủ").isInstanceOf(BusinessException.class);

        dispatchJob.run();
        assertThat(StubIntegrationGateway.receivedFrom(c.tenant()).getLast().body())
                .contains("\"jobType\":\"EINVOICE_ADJUST\"", "\"reason\":\"Hàng lỗi\"", "\"number\":\"00000001\"");
        postResult(Objects.requireNonNull(approved.getEinvoiceJobId()), issued("00000002"), gateway())
                .andExpect(status().isNoContent());
        resultJob.run();
        processor.processBatch();
        SalesReturn posted = load(c, id, returns::get);
        assertThat(posted.getStatus()).isEqualTo(DocumentStatus.POSTED);
        assertThat(entries(c, "SALES_RETURN", id))
                .containsExactlyInAnyOrder("521 100000", "33311 10000", "131 -110000");
        assertThat(openItem(c, invoice.requireId()))
                .as("đóng một phần hóa đơn gốc")
                .endsWith(" 330000");

        // Đảo phiếu nhập sau khi chứng từ đã ghi sổ: SAL-RET-REV, rồi nhập lại được.
        StockMove reversal = as(c, c.maker(), () -> moves.reverse(receipt.requireId(), null, null), KEEPER);
        post(c, reversal.requireId());
        processor.processBatch();
        assertThat(entries(c, "STOCK_RECEIPT", reversal.requireId())).containsExactlyInAnyOrder("632 100", "156 -100");
        receiveGoods(c, id, null);

        integrityJob.run();
        assertThat(count(c, "select count(*) from plt.document_integrity_issue where document_id = :id", id))
                .isZero();
        mvc.perform(get("/api/sales-returns/" + id + "/einvoice-xml")
                        .with(authentication(TestPrincipals.user(c.tenant(), c.maker(), RETURNS))))
                .andExpect(status().isOk());
    }

    @Test
    void anAllowanceThenAFullReturnBringTheInvoiceToExactlyZero() throws Exception {
        Company c = company("TL2");
        SalesInvoice invoice = posted(c, delivered(c, "3", "33333").line(), "3", "00000001");
        UUID line = invoice.sortedLines().getFirst().requireId();

        SalesReturn allowance = approveReturn(
                c,
                submit(
                        c,
                        create(c, SalesReturnKind.ALLOWANCE, invoice.requireId(), line, "10001")
                                .requireId()));
        assertThat(allowance.getVatAmount()).as("10% của 10.001").isEqualByComparingTo("1000");
        assertThatThrownBy(() -> receiveGoods(c, allowance.requireId(), null))
                .as("giảm giá không có hàng về")
                .satisfies(e -> assertCode(e, SalesErrorCode.RETURN_NOT_OPEN));
        assertThatThrownBy(() -> create(c, SalesReturnKind.ALLOWANCE, invoice.requireId(), line, "90000"))
                .satisfies(e -> assertCode(e, SalesErrorCode.RETURN_EXCEEDS_INVOICE));

        // Trả một cái rồi trả hai cái còn lại: lần cuối nhận đúng phần dư, tổng giảm bằng đúng hóa đơn.
        SalesReturn one = approveReturn(
                c,
                submit(
                        c,
                        create(c, SalesReturnKind.RETURN, invoice.requireId(), line, "1")
                                .requireId()));
        SalesReturn rest = approveReturn(
                c,
                submit(
                        c,
                        create(c, SalesReturnKind.RETURN, invoice.requireId(), line, "2")
                                .requireId()));
        assertThat(allowance.getTotalAmount().add(one.getTotalAmount()).add(rest.getTotalAmount()))
                .isEqualByComparingTo(invoice.getTotalAmount());
        int number = 10;
        for (SalesReturn done : List.of(allowance, one, rest)) {
            postResult(Objects.requireNonNull(done.getEinvoiceJobId()), issued("000000" + number++), gateway())
                    .andExpect(status().isNoContent());
        }
        resultJob.run();
        processor.processBatch();
        assertThat(openItem(c, invoice.requireId())).endsWith(" 0");
    }

    @Test
    void returnsApprovedTogetherNeverExceedTheInvoiceAndStaleAmountsAreRefused() throws Exception {
        Company c = company("TL3");
        SalesInvoice invoice = posted(c, delivered(c, "4", "50000").line(), "4", "00000001");
        UUID line = invoice.sortedLines().getFirst().requireId();
        List<UUID> ids = List.of(
                submit(
                        c,
                        create(c, SalesReturnKind.RETURN, invoice.requireId(), line, "3")
                                .requireId()),
                submit(
                        c,
                        create(c, SalesReturnKind.RETURN, invoice.requireId(), line, "3")
                                .requireId()));
        AtomicInteger next = new AtomicInteger();
        List<Concurrency.Outcome<DocumentStatus>> outcomes = Concurrency.runTogether(
                2,
                Duration.ofSeconds(30),
                () -> approveReturn(c, ids.get(next.getAndIncrement())).getStatus());
        assertThat(outcomes).filteredOn(Concurrency.Outcome::isSuccess).hasSize(1);
        assertThat(outcomes)
                .filteredOn(outcome -> !outcome.isSuccess())
                .singleElement()
                .satisfies(outcome -> assertCode(outcome.error(), SalesErrorCode.RETURN_EXCEEDS_INVOICE));

        // Giảm giá duyệt trước làm số tiền của lần trả hàng đã trình thành cũ.
        UUID last = submit(
                c,
                create(c, SalesReturnKind.RETURN, invoice.requireId(), line, "1")
                        .requireId());
        approveReturn(
                c,
                submit(
                        c,
                        create(c, SalesReturnKind.ALLOWANCE, invoice.requireId(), line, "5000")
                                .requireId()));
        assertThatThrownBy(() -> approveReturn(c, last)).satisfies(e -> assertCode(e, SalesErrorCode.RETURN_STALE));
    }

    @Test
    void onlyIssuedInvoicesCanBeReturnedAndRejectionsAreReissued() throws Exception {
        Company c = company("TL4");
        Company other = company("TL5");
        UUID deliveryLine = delivered(c, "4", "50000").line();
        SalesInvoice pending = approved(c, deliveryLine, "1");
        assertThatThrownBy(() -> create(
                        c,
                        SalesReturnKind.RETURN,
                        pending.requireId(),
                        pending.sortedLines().getFirst().requireId(),
                        "1"))
                .as("hóa đơn chưa phát hành")
                .satisfies(e -> assertCode(e, SalesErrorCode.RETURN_INVALID));
        SalesInvoice invoice = posted(c, deliveryLine, "2", "00000005");
        UUID line = invoice.sortedLines().getFirst().requireId();
        UUID id = create(c, SalesReturnKind.RETURN, invoice.requireId(), line, "1")
                .requireId();
        assertThatThrownBy(() -> load(other, id, returns::get))
                .satisfies(e -> assertCode(e, CommonErrorCode.NOT_FOUND));
        assertThat(count(other, "select count(*) from sal.sales_return where id = :id", id))
                .isZero();
        assertThatThrownBy(() -> as(c, c.maker(), () -> returns.get(id), INVOICING))
                .isInstanceOf(AccessDeniedException.class);
        submit(c, id);
        assertThatThrownBy(() ->
                        as(c, c.maker(), () -> returns.approve(id, version(returns.get(id)), null, null), RETURNS))
                .as("người lập không tự duyệt")
                .isInstanceOf(BusinessException.class);
        SalesReturn approved = approveReturn(c, id);
        UUID first = Objects.requireNonNull(approved.getEinvoiceJobId());
        postResult(first, "{\"outcome\":\"FAILED\",\"error\":\"Sai mẫu số\"}", gateway())
                .andExpect(status().isNoContent());
        resultJob.run();
        assertThat(load(c, id, returns::get).getEinvoiceError()).isEqualTo("Sai mẫu số");
        SalesReturn again = as(c, c.approver(), () -> returns.reissue(id, version(returns.get(id))), RETURNS);
        assertThat(again.getEinvoiceJobId()).isNotEqualTo(first);
        assertThat(again.getEinvoiceStatus()).isEqualTo(EInvoiceStatus.PENDING_ISSUE);

        // REST: phần còn lại của hóa đơn, lập chứng từ, field sai loại bị từ chối.
        var user = authentication(TestPrincipals.user(c.tenant(), c.maker(), RETURNS));
        mvc.perform(get("/api/sales-returns/returnable-lines")
                        .param("invoiceId", invoice.requireId().toString())
                        .with(user))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].remainingQuantity").value("1.0000"))
                .andExpect(jsonPath("$[0].remainingAmount").value("50000"));
        String body = "{\"kind\":\"ALLOWANCE\",\"invoiceId\":\"" + invoice.requireId() + "\",\"docDate\":\"" + DAY
                + "\",\"reason\":\"Giảm giá\",\"lines\":[{\"invoiceLineId\":\"" + line + "\",%s}]}";
        mvc.perform(postJson("/api/sales-returns", body.formatted("\"amount\":\"1000\""))
                        .with(user))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value("1100"));
        mvc.perform(postJson("/api/sales-returns", body.formatted("\"quantity\":\"1\""))
                        .with(user))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-SAL-RETURN-INVALID"));
    }

    private SalesReturn create(Company c, SalesReturnKind kind, UUID invoice, UUID line, String value) {
        boolean goods = kind == SalesReturnKind.RETURN;
        BigDecimal number = new BigDecimal(value);
        return as(
                c,
                c.maker(),
                () -> returns.create(
                        kind,
                        invoice,
                        new SalesReturnService.ReturnContent(
                                DAY,
                                goods ? c.warehouse() : null,
                                "Hàng lỗi",
                                List.of(new SalesReturnService.LineInput(
                                        line, goods ? number : null, goods ? null : number)))),
                RETURNS);
    }

    private UUID submit(Company c, UUID id) {
        as(c, c.maker(), () -> returns.submit(id, null), RETURNS);
        return id;
    }

    private SalesReturn approveReturn(Company c, UUID id) {
        return as(c, c.approver(), () -> returns.approve(id, version(returns.get(id)), null, null), RETURNS);
    }

    private SalesReturn load(Company c, UUID id, Function<UUID, SalesReturn> getter) {
        return as(c, c.maker(), () -> getter.apply(id), RETURNS);
    }

    /** Nhập kho hàng trả lại; {@code quantity} trống thì nhập hết phần chưa về. */
    private StockMove receiveGoods(Company c, UUID salesReturn, String quantity) {
        List<StockMoveService.LineInput> lines = quantity == null
                ? null
                : List.of(new StockMoveService.LineInput(
                        inTenant(
                                c,
                                () -> jdbc.sql("select id from sal.sales_return_line where sales_return_id = :id")
                                        .param("id", salesReturn)
                                        .query(UUID.class)
                                        .single()),
                        null,
                        null,
                        new BigDecimal(quantity),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null));
        StockMove draft = as(
                c,
                c.maker(),
                () -> moves.createFromSource(
                        new StockMoveService.SourceInput("SALES_RETURN", salesReturn, DAY, null, lines)),
                KEEPER);
        post(c, draft.requireId());
        return draft;
    }
}
