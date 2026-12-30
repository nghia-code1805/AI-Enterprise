package vn.mep.sales.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.accounting.internal.gl.FiscalPeriodService;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.item.ItemService;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.masterdata.internal.partner.CustomerService;
import vn.mep.masterdata.internal.uom.UomService;
import vn.mep.masterdata.internal.warehouse.WarehouseService;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportTarget;
import vn.mep.platform.kernel.PermissionGrant;
import vn.mep.platform.kernel.TenantInitializer;
import vn.mep.sales.internal.order.SalesOrder;
import vn.mep.sales.internal.order.SalesOrderService;
import vn.mep.sales.internal.pricelist.SalesLinePricing;
import vn.mep.sales.internal.quotation.Quotation;
import vn.mep.sales.internal.quotation.QuotationService;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.CoversDocumentScope;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;

/**
 * Phạm vi đơn vị của báo giá và đơn bán (ADR 0074): công ty có chi nhánh A (dưới nó một cửa hàng) và chi nhánh B. Người của A không
 * thấy, không mở, không ghi được chứng từ của B; quyền ở A bao gồm cửa hàng; quyền ở công ty bao gồm mọi chi nhánh.
 */
@MepWorkerIntegrationTest
@CoversDocumentScope({"QUOTATION", "SALES_ORDER"})
class SalesScopeIT {

    private static final LocalDate DAY = LocalDate.of(2026, 6, 15);
    private static final PageRequest PAGE = PageRequest.of(0, 50, Sort.by("id"));
    private static final String[] SALES = {
        "sales.order:read",
        "sales.order:create",
        "sales.order:approve",
        "sales.order:cancel",
        "sales.quote:read",
        "sales.quote:create",
        "sales.quote:approve"
    };

    private static final SalesOrderService.Filter ANY_ORDER =
            new SalesOrderService.Filter(null, null, null, null, null, null, false);
    private static final QuotationService.Filter ANY_QUOTATION =
            new QuotationService.Filter(null, null, null, null, false);

    @Autowired
    QuotationService quotations;

    @Autowired
    SalesOrderService orders;

    @Autowired
    CustomerService customers;

    @Autowired
    UomService uoms;

    @Autowired
    ItemService items;

    @Autowired
    WarehouseService warehouses;

    @Autowired
    FiscalPeriodService periods;

    @Autowired
    List<TenantInitializer> initializers;

    @Autowired
    List<ImportTarget> importTargets;

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MutableClock clock;

    private UUID tenant = UUID.randomUUID();
    private UUID company = UUID.randomUUID();
    private UUID branchA = UUID.randomUUID();
    private UUID shopA = UUID.randomUUID();
    private UUID branchB = UUID.randomUUID();
    private UUID uom = UUID.randomUUID();
    private UUID goods = UUID.randomUUID();
    private UUID warehouse = UUID.randomUUID();
    private UUID customer = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        clock.setInstant(Instant.parse("2026-06-15T03:00:00Z"));
        tenant = TenantFixtures.newTenant();
        company = UUID.randomUUID();
        branchA = TenantFixtures.newBranch(tenant, company);
        shopA = TenantFixtures.newBranch(tenant, branchA);
        branchB = TenantFixtures.newBranch(tenant, company);
        AsTenantUser.run(
                tenant,
                () -> {
                    periods.openYear(2026);
                    uom = uoms.create("CAI", "Cái", 0).requireId();
                    goods = items.create("HH", "Ghế", ItemType.MERCHANDISE, null, uom, ItemTracking.NONE, false, null)
                            .requireId();
                    warehouse = warehouses
                            .create("K1", "Kho chung", WarehouseType.STANDARD, company, null)
                            .requireId();
                    customer =
                            customers.create("KH", "Khách hàng", null, null, 30).requireId();
                    tx.executeWithoutResult(s -> initializers.forEach(TenantInitializer::initializeCurrentTenant));
                },
                "masterdata.uom:create",
                "masterdata.item:create",
                "masterdata.warehouse:create",
                "masterdata.customer:create",
                "accounting.period:create");
        AsTenantUser.run(tenant, () -> customers.approve(customer, 0), "masterdata.customer:approve");
        everywhere(() -> tx.execute(s -> jdbc.sql("update md.customer set credit_limit = 900000000 where id = :id")
                .param("id", customer)
                .update()));
    }

    @Test
    void listsShowOnlyTheBranchesWithinScope() {
        Set<UUID> ofA = Set.of(order(branchA), order(shopA));
        Set<UUID> all = new HashSet<>(ofA);
        all.add(order(branchB));
        UUID quotationA = quotation(shopA);
        UUID quotationB = quotation(branchB);

        assertThat(orderIds(branchA)).isEqualTo(ofA);
        assertThat(orderIds(company)).isEqualTo(all);
        assertThat(orderIds(null)).isEqualTo(all);
        assertThat(quotationIds(branchA)).containsExactly(quotationA);
        assertThat(quotationIds(branchB)).containsExactly(quotationB);
        // Số dòng của cả danh sách cũng đã lọc, không chỉ trang đang xem.
        assertThat(at(branchA, () -> orders.page(DAY, DAY, ANY_ORDER, PageRequest.of(0, 1)))
                        .getTotalElements())
                .isEqualTo(2);
        assertThat(at(
                                branchA,
                                () -> orders.page(
                                        DAY,
                                        DAY,
                                        new SalesOrderService.Filter(null, null, null, branchB, null, null, false),
                                        PAGE))
                        .getTotalElements())
                .as("lọc sang đơn vị ngoài phạm vi thì trống, không lộ ra")
                .isZero();
        // Đơn vị lạ không mở ra gì.
        assertThat(orderIds(UUID.randomUUID())).isEmpty();
    }

    @Test
    void openingADocumentOfAnotherBranchLooksLikeItDoesNotExist() {
        UUID order = order(branchB);
        UUID quotation = quotation(branchB);
        refused(CommonErrorCode.NOT_FOUND, () -> at(branchA, () -> orders.get(order)));
        refused(CommonErrorCode.NOT_FOUND, () -> at(branchA, () -> orders.history(order)));
        refused(CommonErrorCode.NOT_FOUND, () -> at(branchA, () -> quotations.get(quotation)));
        refused(CommonErrorCode.NOT_FOUND, () -> at(branchA, () -> quotations.history(quotation)));
        // Quyền ở cửa hàng không lên tới chi nhánh.
        UUID above = order(branchA);
        refused(CommonErrorCode.NOT_FOUND, () -> at(shopA, () -> orders.get(above)));
        assertThat(at(branchB, () -> orders.get(order)).getOrgUnitId()).isEqualTo(branchB);
    }

    @Test
    void ordersOfAnotherBranchCannotBeWritten() {
        forbidden(() -> at(branchA, () -> orders.create(orderContent(branchB))));
        UUID draft = order(branchB);
        forbidden(() -> at(branchA, () -> orders.update(draft, 0, orderContent(branchB))));
        forbidden(() -> at(branchA, () -> orders.submit(draft, null)));
        forbidden(() -> at(branchA, () -> delete(() -> orders.delete(draft, 0))));
        UUID own = order(branchA);
        forbidden(() -> at(branchA, () -> orders.update(own, 0, orderContent(branchB))));
        assertThat(at(branchA, () -> orders.update(own, 0, orderContent(shopA))).getOrgUnitId())
                .as("chuyển trong phạm vi thì được")
                .isEqualTo(shopA);

        SalesOrder pending = at(branchB, () -> orders.submit(draft, null)).order();
        forbidden(() -> at(branchA, () -> orders.approve(draft, version(pending), null, null)));
        forbidden(() -> at(branchA, () -> orders.returnToDraft(draft, version(pending), "Trả về cho đúng chi nhánh")));
        SalesOrder approved = at(company, () -> orders.approve(draft, version(pending), null, null));
        assertThat(approved.getStatus()).as("quản lý ở công ty duyệt được").isEqualTo(DocumentStatus.APPROVED);
        forbidden(() -> at(branchA, () -> orders.close(draft, version(approved), "Khách không lấy hàng nữa")));
        assertThat(at(branchB, () -> orders.close(draft, version(approved), "Khách không lấy hàng nữa"))
                        .isClosed())
                .isTrue();
    }

    @Test
    void quotationsOfAnotherBranchCannotBeWrittenOrTurnedIntoOrders() {
        forbidden(() -> at(branchA, () -> quotations.create(quotationContent(branchB))));
        UUID draft = quotation(branchB);
        forbidden(() -> at(branchA, () -> quotations.update(draft, 0, quotationContent(branchB))));
        forbidden(() -> at(branchA, () -> quotations.submit(draft, null)));
        forbidden(() -> at(branchA, () -> delete(() -> quotations.delete(draft, 0))));
        UUID own = quotation(branchA);
        forbidden(() -> at(branchA, () -> quotations.update(own, 0, quotationContent(branchB))));

        Quotation pending = at(branchB, () -> quotations.submit(draft, null));
        long version = Objects.requireNonNull(pending.getVersion());
        forbidden(() -> at(branchA, () -> quotations.approve(draft, version, null, null)));
        forbidden(() -> at(branchA, () -> quotations.returnToDraft(draft, version, "Trả về cho đúng chi nhánh")));
        at(company, () -> quotations.approve(draft, version, null, null));

        SalesOrderService.FromQuotationInput input =
                new SalesOrderService.FromQuotationInput(draft, DAY, warehouse, null, null);
        QuotationService.Filter waiting = new QuotationService.Filter(null, null, null, null, true);
        assertThat(quotationIds(company, waiting)).as("bản nháp chưa chờ").containsExactly(draft);
        forbidden(() -> at(branchA, () -> orders.createFromQuotation(input)));
        SalesOrder made = at(branchB, () -> orders.createFromQuotation(input));
        assertThat(made.getOrgUnitId()).isEqualTo(branchB);
        assertThat(quotationIds(company, waiting)).isEmpty();
        assertThat(at(branchB, () -> quotations.get(draft)).getSalesOrderId()).isEqualTo(made.requireId());
        assertThat(at(company, () -> quotations.page(DAY, DAY, ANY_QUOTATION, PAGE)).stream()
                        .filter(row -> row.requireId().equals(draft))
                        .map(Quotation::getSalesOrderId))
                .containsExactly(made.requireId());
        order(branchB);
        SalesOrderService.Filter ofQuotation = new SalesOrderService.Filter(null, null, null, null, null, draft, false);
        assertThat(at(company, () -> orders.page(DAY, DAY, ofQuotation, PAGE)).map(SalesOrder::requireId))
                .containsExactly(made.requireId());
    }

    /** Quyền xem rộng hơn quyền lập: thấy đơn của chi nhánh khác nhưng không sửa được. */
    @Test
    void eachPermissionIsJudgedByItsOwnScope() {
        UUID other = order(branchB);
        MepAuthenticationToken seller =
                user(new PermissionGrant("sales.order:read", null), new PermissionGrant("sales.order:create", branchA));
        assertThat(as(seller, () -> orders.get(other)).requireId()).isEqualTo(other);
        forbidden(() -> as(seller, () -> orders.submit(other, null)));
    }

    @Test
    void theApiAnswers404ForReadingAnd403ForWriting() throws Exception {
        UUID other = order(branchB);
        var outsider = authentication(user(grants(branchA)));
        mvc.perform(get("/api/sales-orders/" + other).with(outsider))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MEP-API-NOT-FOUND"));
        mvc.perform(MockMvcRequestBuilders.delete("/api/sales-orders/" + other)
                        .header("If-Match", "\"0\"")
                        .with(outsider))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-API-FORBIDDEN"));
        mvc.perform(get("/api/documents/SALES_ORDER/" + other + "/approval").with(outsider))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/sales-orders/" + order(shopA)).with(outsider)).andExpect(status().isOk());
    }

    @Test
    void theOpeningOrderFileRejectsRowsOfAnotherBranch() {
        ImportTarget target = importTargets.stream()
                .filter(candidate -> candidate.kind().equals("OPENING_SALES_ORDER"))
                .findFirst()
                .orElseThrow();
        String codeA = codeOf(shopA);
        String codeB = codeOf(branchB);
        List<ImportRecord> rows = List.of(openingRow(2, "DH-1", codeA), openingRow(3, "DH-2", codeB));
        assertThat(issues(branchA, target, rows)).singleElement().satisfies(issue -> {
            assertThat(issue.rowNo()).isEqualTo(3);
            assertThat(issue.column()).isEqualTo("org_unit_code");
        });
        assertThat(issues(company, target, rows)).isEmpty();
    }

    // ---- trợ giúp ----

    private static ImportRecord openingRow(int rowNo, String orderNo, String unitCode) {
        return new ImportRecord(
                rowNo,
                Map.of(
                        "order_no", orderNo,
                        "conversion_date", "2026-06-01",
                        "customer_code", "KH",
                        "warehouse_code", "K1",
                        "org_unit_code", unitCode,
                        "item_code", "HH",
                        "uom_code", "CAI",
                        "quantity", "1",
                        "unit_price", "1000"));
    }

    private List<ImportIssue> issues(UUID unit, ImportTarget target, List<ImportRecord> rows) {
        return at(unit, () -> Objects.requireNonNull(tx.execute(s -> target.validate(rows))));
    }

    private String codeOf(UUID unit) {
        return everywhere(() -> tx.execute(s -> jdbc.sql("select code from md.org_unit where id = :id")
                .param("id", unit)
                .query(String.class)
                .single()));
    }

    private UUID order(UUID unit) {
        return everywhere(() -> orders.create(orderContent(unit))).requireId();
    }

    private UUID quotation(UUID unit) {
        return everywhere(() -> quotations.create(quotationContent(unit))).requireId();
    }

    private SalesOrderService.OrderContent orderContent(UUID unit) {
        return new SalesOrderService.OrderContent(unit, DAY, customer, warehouse, null, "Bán ghế", lines());
    }

    private QuotationService.QuotationContent quotationContent(UUID unit) {
        return new QuotationService.QuotationContent(unit, DAY, customer, null, "Báo giá ghế", lines());
    }

    private List<SalesLinePricing.LineInput> lines() {
        return List.of(new SalesLinePricing.LineInput(goods, uom, BigDecimal.ONE, new BigDecimal("1000000"), null));
    }

    private Set<UUID> orderIds(@Nullable UUID unit) {
        return new HashSet<>(at(unit, () -> orders.page(DAY, DAY, ANY_ORDER, PAGE))
                .map(SalesOrder::requireId)
                .getContent());
    }

    private Set<UUID> quotationIds(UUID unit) {
        return quotationIds(unit, ANY_QUOTATION);
    }

    private Set<UUID> quotationIds(UUID unit, QuotationService.Filter filter) {
        return new HashSet<>(at(unit, () -> quotations.page(DAY, DAY, filter, PAGE))
                .map(Quotation::requireId)
                .getContent());
    }

    private static long version(SalesOrder order) {
        return Objects.requireNonNull(order.getVersion());
    }

    private static boolean delete(Runnable action) {
        action.run();
        return true;
    }

    private static void forbidden(ThrowingCallable action) {
        refused(CommonErrorCode.FORBIDDEN, action);
    }

    private static void refused(ErrorCode code, ThrowingCallable action) {
        assertThatThrownBy(action)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    private <T> T everywhere(Supplier<T> action) {
        return at(null, action);
    }

    /** Người mới, mọi quyền bán hàng giao ở {@code unit} (null là cả doanh nghiệp). */
    private <T> T at(@Nullable UUID unit, Supplier<T> action) {
        return AsTenantUser.callWithScopedGrants(tenant, UUID.randomUUID(), unit, action, SALES);
    }

    private <T> T as(MepAuthenticationToken token, Supplier<T> action) {
        return AsTenantUser.callAs(token, action);
    }

    private static PermissionGrant[] grants(UUID unit) {
        PermissionGrant[] grants = new PermissionGrant[SALES.length];
        for (int i = 0; i < SALES.length; i++) {
            grants[i] = new PermissionGrant(SALES[i], unit);
        }
        return grants;
    }

    private MepAuthenticationToken user(PermissionGrant... grants) {
        UUID id = UUID.randomUUID();
        return new MepAuthenticationToken(new CurrentUser(id, tenant, "user-" + id, "user", Set.of(grants)));
    }
}
