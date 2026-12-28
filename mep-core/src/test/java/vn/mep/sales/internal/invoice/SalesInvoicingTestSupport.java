package vn.mep.sales.internal.invoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.accounting.internal.gl.FiscalPeriodService;
import vn.mep.finance.internal.cash.CashAccountService;
import vn.mep.finance.internal.cash.CashKind;
import vn.mep.finance.internal.receipt.ReceiptKind;
import vn.mep.finance.internal.receipt.ReceiptService;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.internal.movement.StockMove;
import vn.mep.inventory.internal.movement.StockMoveService;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.item.ItemService;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.masterdata.internal.partner.CustomerService;
import vn.mep.masterdata.internal.uom.UomService;
import vn.mep.masterdata.internal.warehouse.WarehouseService;
import vn.mep.platform.internal.document.DocumentIntegrityJob;
import vn.mep.platform.internal.integration.IntegrationDispatchJob;
import vn.mep.platform.internal.integration.IntegrationResultJob;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.security.ServiceClient;
import vn.mep.platform.kernel.BaseEntity;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.platform.kernel.TenantInitializer;
import vn.mep.sales.internal.order.SalesOrder;
import vn.mep.sales.internal.order.SalesOrderService;
import vn.mep.sales.internal.pricelist.SalesLinePricing;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;

/** Dữ liệu và thao tác dùng chung của test hóa đơn bán và hàng bán bị trả lại; mỗi test một doanh nghiệp riêng. */
public abstract class SalesInvoicingTestSupport {

    protected static final Instant NOW = Instant.parse("2026-06-15T03:00:00Z");
    protected static final LocalDate DAY = LocalDate.of(2026, 6, 15);

    protected static final String[] SALES = {
        "sales.order:read", "sales.order:create", "sales.order:approve", "masterdata.customer:read"
    };
    protected static final String[] INVOICING = {
        "sales.invoice:read", "sales.invoice:create", "sales.invoice:approve", "platform.integration-job:read"
    };
    protected static final String[] KEEPER = {
        "inventory.stock-move:read", "inventory.stock-move:create", "inventory.stock-move:approve"
    };
    protected static final String[] TREASURER = {
        "finance.cash-account:create", "finance.receipt:read", "finance.receipt:create", "finance.receipt:approve"
    };
    protected static final String[] MASTER = {
        "masterdata.uom:create",
        "masterdata.item:create",
        "masterdata.warehouse:create",
        "masterdata.customer:create",
        "accounting.period:create"
    };
    protected static final String XML = "<HDon>Hóa đơn thử</HDon>";

    @Autowired
    protected SalesInvoiceService invoices;

    @Autowired
    protected SalesOrderService orders;

    @Autowired
    protected StockMoveService moves;

    @Autowired
    protected CashAccountService cashAccounts;

    @Autowired
    protected ReceiptService receipts;

    @Autowired
    protected CustomerService customers;

    @Autowired
    protected UomService uoms;

    @Autowired
    protected ItemService items;

    @Autowired
    protected WarehouseService warehouses;

    @Autowired
    protected FiscalPeriodService periods;

    @Autowired
    protected List<TenantInitializer> initializers;

    @Autowired
    protected IntegrationDispatchJob dispatchJob;

    @Autowired
    protected IntegrationResultJob resultJob;

    @Autowired
    protected OutboxProcessor processor;

    @Autowired
    protected DocumentIntegrityJob integrityJob;

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected JdbcClient jdbc;

    @Autowired
    protected TransactionTemplate tx;

    @Autowired
    protected MutableClock clock;

    /** Doanh nghiệp có đơn vị mang mã số thuế, khách hàng hạn mức 100 triệu (nợ 30 ngày), kho có 100 ghế giá vốn 100. */
    protected record Company(
            UUID tenant, UUID org, UUID uom, UUID goods, UUID warehouse, UUID customer, UUID maker, UUID approver) {}

    /** Một lần giao: đơn bán, dòng đơn, phiếu xuất và dòng giao hàng. */
    protected record Delivered(UUID order, UUID orderLine, UUID move, UUID line) {}

    @BeforeEach
    protected void setUp() {
        clock.setInstant(NOW);
    }

    // ---- hỗ trợ ----

    protected Company company(String code) {
        UUID tenant = TenantFixtures.newTenant();
        UUID org = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        Company c = AsTenantUser.callAsUser(
                tenant,
                UUID.randomUUID(),
                () -> {
                    periods.openYear(2026);
                    UUID uom = uoms.create(code + "-CAI", "Cái", 0).requireId();
                    UUID goods = items.create(
                                    code + "-HH01",
                                    "Ghế G01",
                                    ItemType.MERCHANDISE,
                                    null,
                                    uom,
                                    ItemTracking.NONE,
                                    false,
                                    null)
                            .requireId();
                    UUID warehouse = warehouses
                            .create(code + "-K1", "Kho chính", WarehouseType.STANDARD, org, null)
                            .requireId();
                    UUID customer = customers
                            .create(code + "-KH", "Khách hàng " + code, null, null, 30)
                            .requireId();
                    tx.executeWithoutResult(s -> initializers.forEach(TenantInitializer::initializeCurrentTenant));
                    return new Company(
                            tenant, org, uom, goods, warehouse, customer, UUID.randomUUID(), UUID.randomUUID());
                },
                MASTER);
        as(c, UUID.randomUUID(), () -> customers.approve(c.customer(), 0), "masterdata.customer:approve");
        update(c, "update md.customer set credit_limit = 100000000 where id = :id", c.customer());
        update(
                c,
                "update md.org_unit set tax_code = '0101234567', address = 'Số 1 đường Sản Xuất' where id = :id",
                c.org());
        StockMove opening = as(
                c,
                c.maker(),
                () -> moves.create(new StockMoveService.ManualInput(
                        MoveType.OPENING,
                        DAY,
                        c.warehouse(),
                        null,
                        null,
                        List.of(new StockMoveService.LineInput(
                                null,
                                c.goods(),
                                c.uom(),
                                new BigDecimal("100"),
                                new BigDecimal("100"),
                                null,
                                null,
                                null,
                                null,
                                null)))),
                KEEPER);
        post(c, opening.requireId());
        return c;
    }

    protected void post(Company c, UUID move) {
        as(c, c.maker(), () -> moves.submit(move, null), KEEPER);
        as(c, c.approver(), () -> moves.approve(move, 1, null, null), KEEPER);
    }

    protected SalesOrder order(Company c, String quantity, String price) {
        SalesOrder draft = as(
                c,
                c.maker(),
                () -> orders.create(new SalesOrderService.OrderContent(
                        c.org(),
                        DAY,
                        c.customer(),
                        c.warehouse(),
                        null,
                        "Bán ghế",
                        List.of(new SalesLinePricing.LineInput(
                                c.goods(), c.uom(), new BigDecimal(quantity), new BigDecimal(price), null)))),
                SALES);
        return as(c, c.maker(), () -> orders.submit(draft.requireId(), null), SALES)
                .order();
    }

    protected BigDecimal exposureOfNewOrder(Company c, String quantity, String price) {
        return Objects.requireNonNull(order(c, quantity, price).getCreditExposure());
    }

    /** Đơn bán đã duyệt và giao hết. */
    protected Delivered delivered(Company c, String quantity, String price) {
        SalesOrder order = order(c, quantity, price);
        UUID orderId = order.requireId();
        as(c, c.approver(), () -> orders.approve(orderId, version(orders.get(orderId)), null, null), SALES);
        UUID orderLine = order.sortedLines().getFirst().requireId();
        StockMove move = as(
                c,
                c.maker(),
                () -> moves.createFromSource(new StockMoveService.SourceInput(
                        SalesOrder.DOCUMENT_TYPE,
                        orderId,
                        DAY,
                        null,
                        List.of(new StockMoveService.LineInput(
                                orderLine, null, null, new BigDecimal(quantity), null, null, null, null, null, null)))),
                KEEPER);
        post(c, move.requireId());
        UUID line = inTenant(
                c,
                () -> jdbc.sql("select id from sal.delivery_line where stock_move_id = :m")
                        .param("m", move.requireId())
                        .query(UUID.class)
                        .single());
        return new Delivered(orderId, orderLine, move.requireId(), line);
    }

    protected SalesInvoice create(Company c, UUID customer, UUID deliveryLine, String quantity) {
        return as(
                c,
                c.maker(),
                () -> invoices.create(new SalesInvoiceService.InvoiceContent(
                        c.org(),
                        DAY,
                        customer,
                        "Bán ghế",
                        List.of(new SalesInvoiceService.LineInput(deliveryLine, new BigDecimal(quantity))))),
                INVOICING);
    }

    protected UUID submitted(Company c, UUID deliveryLine, String quantity) {
        UUID id = create(c, c.customer(), deliveryLine, quantity).requireId();
        as(c, c.maker(), () -> invoices.submit(id, null), INVOICING);
        return id;
    }

    protected SalesInvoice approve(Company c, UUID id) {
        return as(c, c.approver(), () -> invoices.approve(id, version(invoices.get(id)), null, null), INVOICING);
    }

    protected SalesInvoice approved(Company c, UUID deliveryLine, String quantity) {
        return approve(c, submitted(c, deliveryLine, quantity));
    }

    protected SalesInvoice load(Company c, UUID id) {
        return as(c, c.maker(), () -> invoices.get(id), INVOICING);
    }

    protected SalesInvoice reissue(Company c, UUID id) {
        return as(c, c.approver(), () -> invoices.reissue(id, version(invoices.get(id))), INVOICING);
    }

    /** Phiếu thu vào quỹ tiền mặt đóng đúng hóa đơn, rồi hạch toán. */
    protected void receive(Company c, UUID invoice, String amount) {
        UUID cash = as(
                        c,
                        c.maker(),
                        () -> cashAccounts.create("QTM", "Quỹ tiền mặt", CashKind.CASH, "111", c.org(), null, null),
                        TREASURER)
                .requireId();
        UUID receipt = as(
                        c,
                        c.maker(),
                        () -> receipts.create(new ReceiptService.ReceiptContent(
                                c.org(),
                                DAY,
                                cash,
                                ReceiptKind.CUSTOMER,
                                c.customer(),
                                null,
                                "Người nộp",
                                new BigDecimal(amount),
                                "Thu tiền hóa đơn",
                                null,
                                List.of(new ReceiptService.Allocation(
                                        "SALES_INVOICE", invoice, new BigDecimal(amount))),
                                List.of())),
                        TREASURER)
                .requireId();
        as(c, c.maker(), () -> receipts.submit(receipt, null), TREASURER);
        as(c, c.approver(), () -> receipts.approve(receipt, version(receipts.get(receipt)), null, null), TREASURER);
        processor.processBatch();
    }

    protected static String issued(String number) throws Exception {
        byte[] xml = XML.getBytes(StandardCharsets.UTF_8);
        return "{\"outcome\":\"SUCCEEDED\",\"einvoice\":{\"series\":\"1C26TAA\",\"number\":\"" + number
                + "\",\"issuedOn\":\"" + DAY + "\",\"lookupCode\":\"ABC123\"},\"documentBase64\":\""
                + Base64.getEncoder().encodeToString(xml) + "\",\"documentSha256\":\""
                + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(xml)) + "\"}";
    }

    protected static MepAuthenticationToken gateway() {
        return new MepAuthenticationToken(new ServiceClient("mep-integration", Set.of("integration.callback:write")));
    }

    protected ResultActions postResult(UUID job, String body, MepAuthenticationToken caller) throws Exception {
        return mvc.perform(
                postJson("/api/integration/jobs/" + job + "/result", body).with(authentication(caller)));
    }

    /** Số đã lập hóa đơn của dòng giao hàng / của dòng đơn bán. */
    protected String invoiced(Company c, Delivered delivered) {
        return inTenant(
                c,
                () -> jdbc.sql("""
                        select d.invoiced_quantity || '/' || l.invoiced_quantity from sal.delivery_line d
                        join sal.sales_order_line l on l.id = d.sales_order_line_id where d.id = :id
                        """)
                        .param("id", delivered.line())
                        .query(String.class)
                        .single());
    }

    protected String jobStatus(Company c, UUID job) {
        return inTenant(
                c,
                () -> jdbc.sql("select status || ' ' || attempts from plt.integration_job where id = :id")
                        .param("id", job)
                        .query(String.class)
                        .single());
    }

    protected String openItem(Company c, UUID invoice) {
        return inTenant(
                c, () -> jdbc.sql("""
                        select source_doc_no || ' ' || due_date || ' ' || open_amount from acc.open_item
                        where source_doc_type = 'SALES_INVOICE' and source_doc_id = :id
                        """).param("id", invoice).query(String.class).single());
    }

    /** Dòng sổ cái của hóa đơn: Nợ dương, Có âm. */
    protected List<String> entry(Company c, UUID invoice) {
        return entries(c, "SALES_INVOICE", invoice);
    }

    /** Dòng sổ cái của một chứng từ: Nợ dương, Có âm. */
    protected List<String> entries(Company c, String docType, UUID document) {
        return inTenant(
                c,
                () -> jdbc.sql("""
                        select jl.account_code || ' ' || (jl.debit - jl.credit)
                        from acc.journal_line jl join acc.journal_entry je on je.id = jl.journal_entry_id
                        where je.source_doc_type = :type and je.source_doc_id = :id
                        """)
                        .param("type", docType)
                        .param("id", document)
                        .query(String.class)
                        .list());
    }

    /** Các dòng EDIT ghi sau lần duyệt cuối. */
    protected List<String> history(Company c, UUID invoice) {
        return inTenant(
                c, () -> jdbc.sql("""
                        select e.action || ':APPROVED' from plt.document_event e
                        where e.document_id = :id and e.action = 'EDIT'
                          and e.seq > (select max(a.seq) from plt.document_event a
                                                where a.document_id = :id and a.action = 'APPROVE')
                        """).param("id", invoice).query(String.class).list());
    }

    protected long count(Company c, String sql, UUID id) {
        return inTenant(c, () -> jdbc.sql(sql).param("id", id).query(Long.class).single());
    }

    protected void update(Company c, String sql, UUID id) {
        inTenant(c, () -> jdbc.sql(sql).param("id", id).update());
    }

    protected static long version(BaseEntity entity) {
        return Objects.requireNonNull(entity.getVersion());
    }

    protected static void assertCode(Throwable thrown, ErrorCode code) {
        assertThat(thrown)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    protected static <T> T as(Company c, UUID user, Supplier<T> action, String... permissions) {
        return AsTenantUser.callAsUser(c.tenant(), user, action, permissions);
    }

    protected <T> T inTenant(Company c, Supplier<T> action) {
        return TenantFixtures.asTenant(c.tenant(), () -> tx.execute(s -> action.get()));
    }

    /** Lập, duyệt, phát hành và hạch toán một hóa đơn. */
    protected SalesInvoice posted(Company c, UUID deliveryLine, String quantity, String number) throws Exception {
        SalesInvoice approved = approved(c, deliveryLine, quantity);
        postResult(Objects.requireNonNull(approved.getEinvoiceJobId()), issued(number), gateway())
                .andExpect(status().isNoContent());
        resultJob.run();
        processor.processBatch();
        return load(c, approved.requireId());
    }
}
