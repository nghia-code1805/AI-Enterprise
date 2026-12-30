package vn.mep.sales.internal.invoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.mep.inventory.internal.movement.StockMove;
import vn.mep.inventory.internal.movement.StockMoveService;
import vn.mep.masterdata.VatCategory;
import vn.mep.platform.kernel.BaseEntity;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.sales.internal.SalesErrorCode;
import vn.mep.sales.internal.order.DeliveryProgress;
import vn.mep.sales.internal.order.SalesOrder;
import vn.mep.sales.internal.order.SalesOrderService;
import vn.mep.sales.internal.pricelist.PriceList;
import vn.mep.sales.internal.pricelist.PriceListService;
import vn.mep.sales.internal.pricelist.PriceListStatus;
import vn.mep.sales.internal.returns.SalesReturn;
import vn.mep.sales.internal.returns.SalesReturnKind;
import vn.mep.sales.internal.returns.SalesReturnService;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.CoversDocumentScope;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.StubIntegrationGateway;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Phạm vi đơn vị của hóa đơn bán, hàng trả lại và hàng chờ hóa đơn (ADR 0074, giao diện C2 phần 2a): hai chi nhánh A, B dưới một công
 * ty, hàng xuất từ kho của công ty. Kèm các cách lọc mới, tiến độ giao và lý do phát hành lỗi.
 */
@MepWorkerIntegrationTest
@CoversDocumentScope({"SALES_INVOICE", "SALES_RETURN"})
class InvoiceScopeIT extends InvoiceReplacementTestSupport {

    private static final PageRequest PAGE = PageRequest.of(0, 50, Sort.by("id"));
    private static final String[] ALL = {
        "sales.order:read",
        "sales.invoice:read",
        "sales.invoice:create",
        "sales.invoice:approve",
        "sales.return:read",
        "sales.return:create",
        "sales.return:approve"
    };
    private static final SalesInvoiceService.Filter ANY_INVOICE =
            new SalesInvoiceService.Filter(null, null, null, null, null, null, null);
    private static final SalesReturnService.Filter ANY_RETURN =
            new SalesReturnService.Filter(null, null, null, null, null, null, null, null);
    private static final SalesOrderService.Filter ANY_ORDER =
            new SalesOrderService.Filter(null, null, null, null, null, null, false);

    @Autowired
    PriceListService priceLists;

    @Test
    void whatWaitsForAnInvoiceAndTheInvoicesStayInTheBranchOfTheOrder() throws Exception {
        Company company = rich("PV1");
        UUID branchA = TenantFixtures.newBranch(company.tenant(), company.org());
        Company b = inBranch(company, TenantFixtures.newBranch(company.tenant(), company.org()));
        UUID branchB = b.org();
        Delivered delivered = delivered(b, "10", "100000");
        delivered(b, "2", "90000");

        assertThat(at(b, branchA, invoices::awaitingInvoices).items()).isEmpty();
        assertThat(at(b, branchB, invoices::awaitingInvoices).items())
                .singleElement()
                .satisfies(waiting -> {
                    assertThat(waiting.getCustomerId()).isEqualTo(b.customer());
                    assertThat(waiting.getOrgUnitId())
                            .as("đơn vị của đơn bán, không phải của kho")
                            .isEqualTo(branchB);
                    assertThat(waiting.getDeliveries()).isEqualTo(2);
                    assertThat(waiting.getLines()).isEqualTo(2);
                    assertThat(waiting.getOldest()).isEqualTo(DAY);
                });
        assertThat(at(b, branchA, () -> invoices.deliveryLines(b.customer(), null, null, PAGE)))
                .isEmpty();
        assertThat(at(b, branchA, () -> invoices.deliveryLines(null, delivered.order(), null, PAGE)))
                .isEmpty();
        assertThat(at(b, null, () -> invoices.deliveryLines(b.customer(), null, branchA, PAGE)))
                .isEmpty();
        assertThat(at(b, null, () -> invoices.deliveryLines(b.customer(), null, branchB, PAGE)))
                .hasSize(2);
        assertThatThrownBy(() -> at(b, null, () -> invoices.deliveryLines(null, null, null, PAGE)))
                .satisfies(e -> assertCode(e, CommonErrorCode.INVALID_PARAMETER));

        forbidden(() -> at(b, branchA, () -> invoices.create(content(b, delivered))));
        SalesInvoice draft = at(b, branchB, () -> invoices.create(content(b, delivered)));
        UUID id = draft.requireId();
        assertThat(ids(at(b, branchA, () -> invoices.page(DAY, DAY, ANY_INVOICE, PAGE))))
                .isEmpty();
        assertThat(ids(at(b, null, () -> invoices.page(DAY, DAY, ANY_INVOICE, PAGE))))
                .containsExactly(id);
        assertThat(ids(at(b, null, () -> invoices.page(DAY, DAY, narrow(b, "ghe ban", delivered.order()), PAGE))))
                .as("tìm không dấu theo diễn giải, lọc theo đơn bán")
                .containsExactly(id);
        assertThat(ids(at(b, null, () -> invoices.page(DAY, DAY, narrow(b, null, UUID.randomUUID()), PAGE))))
                .isEmpty();
        missing(() -> at(b, branchA, () -> invoices.get(id)));
        missing(() -> at(b, branchA, () -> invoices.history(id)));
        missing(() -> at(b, branchA, () -> invoices.einvoiceXml(id)));
        forbidden(() -> at(b, branchA, () -> invoices.update(id, version(draft), content(b, delivered))));
        Company a = inBranch(company, branchA);
        forbidden(() -> at(b, branchB, () -> invoices.update(id, version(draft), content(a, delivered))));
        forbidden(() -> at(b, branchA, () -> invoices.submit(id, null)));
        forbidden(() -> at(b, branchA, () -> run(() -> invoices.delete(id, version(draft)))));

        SalesInvoice pending = at(b, branchB, () -> invoices.submit(id, null));
        forbidden(() -> at(b, branchA, () -> invoices.approve(id, version(pending), null, null)));
        forbidden(() -> at(b, branchA, () -> invoices.returnToDraft(id, version(pending), "Không đúng chỗ")));
        SalesInvoice sent = at(b, null, () -> invoices.approve(id, version(pending), null, null));
        assertThat(sent.getEinvoiceFailure()).isNull();
        result(sent.getEinvoiceJobId(), rejected());
        SalesInvoice failed = at(b, branchB, () -> invoices.get(id));
        assertThat(failed.getEinvoiceFailure()).isEqualTo(EInvoiceFailure.REJECTED);
        forbidden(() -> at(b, branchA, () -> invoices.cancel(id, version(failed), REASON)));
        forbidden(() -> at(b, branchA, () -> invoices.reissue(id, version(failed))));
        SalesInvoice again = at(b, branchB, () -> invoices.reissue(id, version(failed)));
        assertThat(again.getEinvoiceFailure()).as("đang gửi lại").isNull();
        result(again.getEinvoiceJobId(), issued("00000001"));
        processor.processBatch();
        assertThat(ids(at(b, null, () -> invoices.page(DAY, DAY, narrow(b, "00000001", null), PAGE))))
                .as("tìm theo số hóa đơn điện tử")
                .containsExactly(id);

        forbidden(() -> at(
                b,
                branchA,
                () -> invoices.replace(id, correction(LATER, delivered.line(), "90000", VatCategory.STANDARD))));
        SalesInvoice replacement = at(
                b,
                branchB,
                () -> invoices.replace(id, correction(LATER, delivered.line(), "90000", VatCategory.STANDARD)));
        forbidden(() -> at(
                b,
                branchA,
                () -> invoices.updateReplacement(
                        replacement.requireId(),
                        version(replacement),
                        correction(LATER, delivered.line(), "80000", VatCategory.STANDARD))));
        assertThat(at(b, branchB, invoices::awaitingInvoices).items().getFirst().getLines())
                .as("lần giao đã lên hóa đơn hết thì thôi chờ")
                .isEqualTo(1);
    }

    @Test
    void returnsStayInTheBranchOfTheirInvoiceAndTellHowMuchCameBack() throws Exception {
        Company company = rich("PV2");
        UUID branchA = TenantFixtures.newBranch(company.tenant(), company.org());
        Company b = inBranch(company, TenantFixtures.newBranch(company.tenant(), company.org()));
        UUID branchB = b.org();
        Delivered delivered = delivered(b, "10", "100000");
        SalesInvoice invoice = posted(b, delivered.line(), "4", "00000001");
        UUID invoiceId = invoice.requireId();
        SalesReturnService.ReturnContent content = new SalesReturnService.ReturnContent(
                DAY,
                b.warehouse(),
                "Ghế gãy chân",
                List.of(new SalesReturnService.LineInput(
                        invoice.sortedLines().getFirst().requireId(), new BigDecimal("3"), null)));

        assertThatThrownBy(() -> at(b, branchA, () -> returns.returnableLines(invoiceId)))
                .as("ngoài phạm vi thì như không có hóa đơn này")
                .satisfies(e -> assertCode(e, SalesErrorCode.RETURN_INVALID));
        assertThat(at(b, branchB, () -> returns.returnableLines(invoiceId))).hasSize(1);
        forbidden(() -> at(b, branchA, () -> returns.create(SalesReturnKind.RETURN, invoiceId, content)));
        SalesReturn draft = at(b, branchB, () -> returns.create(SalesReturnKind.RETURN, invoiceId, content));
        UUID id = draft.requireId();
        assertThat(ids(at(b, branchA, () -> returns.page(DAY, DAY, ANY_RETURN, PAGE))))
                .isEmpty();
        assertThat(ids(at(
                        b,
                        null,
                        () -> returns.page(
                                DAY,
                                DAY,
                                new SalesReturnService.Filter(
                                        "gay ghe",
                                        DocumentStatus.DRAFT,
                                        SalesReturnKind.RETURN,
                                        null,
                                        b.customer(),
                                        branchB,
                                        invoiceId,
                                        delivered.order()),
                                PAGE))))
                .containsExactly(id);
        assertThat(ids(at(
                        b,
                        null,
                        () -> returns.page(
                                DAY,
                                DAY,
                                new SalesReturnService.Filter(
                                        null, null, null, null, null, null, null, UUID.randomUUID()),
                                PAGE))))
                .isEmpty();
        missing(() -> at(b, branchA, () -> returns.get(id)));
        missing(() -> at(b, branchA, () -> returns.history(id)));
        missing(() -> at(b, branchA, () -> returns.einvoiceXml(id)));
        forbidden(() -> at(b, branchA, () -> returns.update(id, version(draft), content)));
        forbidden(() -> at(b, branchA, () -> returns.submit(id, null)));
        forbidden(() -> at(b, branchA, () -> run(() -> returns.delete(id, version(draft)))));
        SalesReturn pending = at(b, branchB, () -> returns.submit(id, null));
        forbidden(() -> at(b, branchA, () -> returns.approve(id, version(pending), null, null)));
        forbidden(() -> at(b, branchA, () -> returns.returnToDraft(id, version(pending), "Không đúng chỗ")));
        SalesReturn sent = at(b, null, () -> returns.approve(id, version(pending), null, null));
        result(sent.getEinvoiceJobId(), rejected());
        SalesReturn failed = at(b, branchB, () -> returns.get(id));
        assertThat(failed.getEinvoiceFailure()).isEqualTo(EInvoiceFailure.REJECTED);
        forbidden(() -> at(b, branchA, () -> returns.cancel(id, version(failed), REASON)));
        forbidden(() -> at(b, branchA, () -> returns.reissue(id, version(failed))));

        StockMove receipt = as(
                b,
                b.maker(),
                () -> moves.createFromSource(new StockMoveService.SourceInput(
                        "SALES_RETURN",
                        id,
                        DAY,
                        null,
                        List.of(new StockMoveService.LineInput(
                                sent.sortedLines().getFirst().requireId(),
                                null,
                                null,
                                BigDecimal.ONE,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null)))),
                KEEPER);
        post(b, receipt.requireId());
        mvc.perform(reading(b, "/api/sales-returns/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.einvoiceFailure").value("REJECTED"))
                .andExpect(jsonPath("$.lines[0].quantity").value("3.0000"))
                .andExpect(jsonPath("$.lines[0].receivedQuantity").value("1.0000"));
        mvc.perform(reading(b, "/api/sales-returns?from=2026-06-15&to=2026-06-15&einvoiceStatus=FAILED"))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].einvoiceFailure").value("REJECTED"))
                .andExpect(jsonPath("$.items[0].reason").value("Ghế gãy chân"));
    }

    @Test
    void anInvoiceThatNeverArrivedIsToldApartFromARejectedOne() throws Exception {
        Company c = rich("PV3");
        Delivered delivered = delivered(c, "3", "50000");
        SalesInvoice rejected = rejectedInvoice(c, delivered.line(), "1");
        UUID lost = approved(c, delivered.line(), "1").requireId();
        StubIntegrationGateway.respond(c.tenant(), 503);
        for (int i = 0; i < 6; i++) {
            dispatchJob.run();
            clock.advance(Duration.ofMinutes(31));
        }
        SalesInvoice undelivered = load(c, lost);
        assertThat(undelivered.getEinvoiceStatus()).isEqualTo(EInvoiceStatus.FAILED);
        assertThat(undelivered.getEinvoiceFailure()).isEqualTo(EInvoiceFailure.UNDELIVERED);
        assertThatThrownBy(() -> cancel(c, lost)).satisfies(e -> assertCode(e, SalesErrorCode.NOT_CANCELLABLE));

        Page<SalesInvoice> failed = as(
                c,
                c.maker(),
                () -> invoices.page(
                        DAY,
                        DAY,
                        new SalesInvoiceService.Filter(
                                null, null, InvoiceKind.GOODS, EInvoiceStatus.FAILED, null, null, null),
                        PageRequest.of(0, 50, Sort.by("docNo"))),
                INVOICING);
        assertThat(failed.map(SalesInvoice::getEinvoiceFailure))
                .containsExactly(EInvoiceFailure.REJECTED, EInvoiceFailure.UNDELIVERED);

        // Kết quả từ chối về muộn: áp xong thì thành "bị từ chối", và hủy được.
        result(undelivered.getEinvoiceJobId(), rejected());
        assertThat(load(c, lost).getEinvoiceFailure()).isEqualTo(EInvoiceFailure.REJECTED);
        assertThat(cancel(c, rejected.requireId()).getEinvoiceFailure()).isEqualTo(EInvoiceFailure.REJECTED);
    }

    @Test
    void anOrderShowsHowMuchWasDeliveredAndItsDeliveriesCarryThePriceOfTheOrder() throws Exception {
        Company c = rich("PV4");
        SalesOrder order = order(c, "10", "100000");
        UUID id = order.requireId();
        SalesOrderService.Filter waiting =
                new SalesOrderService.Filter(null, null, null, null, c.warehouse(), null, true);
        assertThat(orderIds(c, waiting)).as("chờ duyệt thì chưa chờ giao").isEmpty();
        as(c, c.approver(), () -> orders.approve(id, version(order), null, null), SALES);
        assertThat(progress(c, id)).isEqualTo(DeliveryProgress.NONE);
        assertThat(orderIds(c, waiting)).containsExactly(id);

        StockMove first = deliver(c, order, "4");
        assertThat(progress(c, id)).isEqualTo(DeliveryProgress.PARTIAL);
        assertThat(orderIds(c, waiting)).containsExactly(id);
        deliver(c, order, "6");
        assertThat(progress(c, id)).isEqualTo(DeliveryProgress.FULL);
        assertThat(orderIds(c, waiting)).isEmpty();
        mvc.perform(reading(c, "/api/sales-orders/" + id))
                .andExpect(jsonPath("$.deliveryProgress").value("FULL"));

        mvc.perform(reading(c, "/api/delivery-lines?salesOrderId=" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].orgUnitId").value(c.org().toString()))
                .andExpect(jsonPath("$.items[0].unitPrice").value("100000.0000"))
                .andExpect(jsonPath("$.items[0].vatCategory").value("STANDARD"));
        mvc.perform(reading(c, "/api/delivery-lines/awaiting-invoice"))
                .andExpect(jsonPath("$.items[0].deliveries").value(2))
                .andExpect(jsonPath("$.more").value(false));
        mvc.perform(reading(c, "/api/delivery-lines")).andExpect(status().isBadRequest());

        UUID line = inTenant(
                c,
                () -> jdbc.sql("select id from sal.delivery_line where stock_move_id = :m")
                        .param("m", first.requireId())
                        .query(UUID.class)
                        .single());
        UUID invoice = create(c, c.customer(), line, "1").requireId();
        mvc.perform(reading(c, "/api/sales-invoices/" + invoice))
                .andExpect(jsonPath("$.lines[0].salesOrderId").value(id.toString()))
                .andExpect(jsonPath("$.lines[0].stockMoveId")
                        .value(first.requireId().toString()))
                .andExpect(jsonPath("$.lines[0].deliveredOn").value(DAY.toString()));

        // Phiếu xuất bị đảo thì lần giao đó không còn trong danh sách, và đơn lại chờ giao.
        as(c, c.maker(), () -> run(() -> invoices.delete(invoice, 0)), INVOICING);
        StockMove reversal = as(c, c.maker(), () -> moves.reverse(first.requireId(), null, null), KEEPER);
        post(c, reversal.requireId());
        mvc.perform(reading(c, "/api/delivery-lines?salesOrderId=" + id))
                .andExpect(jsonPath("$.items.length()").value(1));
        assertThat(progress(c, id)).isEqualTo(DeliveryProgress.PARTIAL);
        assertThat(orderIds(c, waiting)).containsExactly(id);
    }

    @Test
    void priceListsAreFoundByWordsStatusAndCustomerTogether() {
        Company c = rich("PV5");
        UUID general = priceList(c, "BG-CHUNG", "Bảng giá đại lý", null);
        UUID own = priceList(c, "BG-RIENG", "Bảng giá riêng", c.customer());
        assertThat(priceListIds(c, "dai ly", null, null)).containsExactly(general);
        assertThat(priceListIds(c, "bg gia", null, null)).containsExactlyInAnyOrder(general, own);
        assertThat(priceListIds(c, null, PriceListStatus.ACTIVE, c.customer())).containsExactly(own);
        assertThat(priceListIds(c, null, PriceListStatus.INACTIVE, c.customer()))
                .as("trạng thái vẫn lọc khi đã chọn khách hàng")
                .isEmpty();
    }

    // ---- trợ giúp ----

    private static Company inBranch(Company c, UUID unit) {
        return new Company(c.tenant(), unit, c.uom(), c.goods(), c.warehouse(), c.customer(), c.maker(), c.approver());
    }

    private static SalesInvoiceService.InvoiceContent content(Company c, Delivered delivered) {
        return new SalesInvoiceService.InvoiceContent(
                c.org(),
                DAY,
                c.customer(),
                "Bán ghế",
                List.of(new SalesInvoiceService.LineInput(delivered.line(), BigDecimal.TEN)));
    }

    private static SalesInvoiceService.Filter narrow(Company c, @Nullable String q, @Nullable UUID order) {
        return new SalesInvoiceService.Filter(q, null, InvoiceKind.GOODS, null, c.customer(), c.org(), order);
    }

    private StockMove deliver(Company c, SalesOrder order, String quantity) {
        StockMove move = as(
                c,
                c.maker(),
                () -> moves.createFromSource(new StockMoveService.SourceInput(
                        SalesOrder.DOCUMENT_TYPE,
                        order.requireId(),
                        DAY,
                        null,
                        List.of(new StockMoveService.LineInput(
                                order.sortedLines().getFirst().requireId(),
                                null,
                                null,
                                new BigDecimal(quantity),
                                null,
                                null,
                                null,
                                null,
                                null,
                                null)))),
                KEEPER);
        post(c, move.requireId());
        return move;
    }

    private DeliveryProgress progress(Company c, UUID order) {
        return as(c, c.maker(), () -> orders.page(DAY, DAY, ANY_ORDER, PAGE), SALES).stream()
                .filter(row -> row.requireId().equals(order))
                .map(SalesOrder::getDeliveryProgress)
                .findFirst()
                .orElseThrow();
    }

    private List<UUID> orderIds(Company c, SalesOrderService.Filter filter) {
        return ids(as(c, c.maker(), () -> orders.page(DAY, DAY, filter, PAGE), SALES));
    }

    private UUID priceList(Company c, String code, String name, @Nullable UUID customer) {
        PriceListService.Content content = new PriceListService.Content(
                name,
                customer,
                LocalDate.of(2026, 1, 1),
                null,
                List.of(new PriceListService.LineInput(c.goods(), c.uom(), new BigDecimal("120000"))));
        return as(c, c.maker(), () -> priceLists.create(code, content), "sales.price-list:create")
                .requireId();
    }

    private List<UUID> priceListIds(
            Company c, @Nullable String q, @Nullable PriceListStatus status, @Nullable UUID customer) {
        Page<PriceList> page =
                as(c, c.maker(), () -> priceLists.page(q, status, customer, PAGE), "sales.price-list:read");
        return ids(page);
    }

    private static MockHttpServletRequestBuilder reading(Company c, String path) {
        return get(path).with(authentication(TestPrincipals.user(c.tenant(), c.maker(), ALL)));
    }

    /** Người mới, mọi quyền hóa đơn và trả lại giao ở {@code unit} (null là cả doanh nghiệp). */
    private static <T> T at(Company c, @Nullable UUID unit, Supplier<T> action) {
        return AsTenantUser.callWithScopedGrants(c.tenant(), UUID.randomUUID(), unit, action, ALL);
    }

    private static List<UUID> ids(Page<? extends BaseEntity> page) {
        return page.stream().map(BaseEntity::requireId).toList();
    }

    private static boolean run(Runnable action) {
        action.run();
        return true;
    }

    private static void missing(ThrowingCallable action) {
        assertThatThrownBy(action).satisfies(e -> assertCode(e, CommonErrorCode.NOT_FOUND));
    }

    private static void forbidden(ThrowingCallable action) {
        assertThatThrownBy(action).satisfies(e -> assertCode(e, CommonErrorCode.FORBIDDEN));
    }
}
