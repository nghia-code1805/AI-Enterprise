package vn.mep.accounting.internal.reconciliation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import vn.mep.accounting.internal.gl.FiscalPeriodService;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.internal.movement.OverheadUse;
import vn.mep.inventory.internal.movement.StockMove;
import vn.mep.inventory.internal.movement.StockMoveService;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.item.ItemService;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.masterdata.internal.uom.UomService;
import vn.mep.masterdata.internal.warehouse.WarehouseService;
import vn.mep.platform.internal.document.DocumentIntegrityJob;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.TenantInitializer;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * GĐ 2 lát 6a (thiết kế GĐ 2 mục 8, 9, 20): nhập tồn đầu kỳ bằng tệp, và đối chiếu giá trị tồn với sổ cái ở ngày chuyển đổi lẫn ngày
 * quá khứ.
 *
 * <p>Số tính tay (đồng), ngày chuyển đổi 01/02/2027: NVL ở kho 1 là 3 cái 1.000.000 (đơn giá lẻ 333.333,3333), ở kho 2 (đơn vị khác)
 * 7 cái 500.001; hàng hóa lô L1 ở kho 1 là 10 cái 720.000. Tổng 152 là 1.500.001, 156 là 720.000.
 */
@MepWorkerIntegrationTest
class OpeningStockReconciliationIT {

    private static final String URI = "/api/inventory-reconciliation";
    private static final String HEADER =
            "conversion_date,warehouse_code,item_code,location_code,lot_no,expiry_date,manufactured_on,quantity,value\n";
    private static final String[] KEEPER = {
        "inventory.stock-move:read", "inventory.stock-move:create", "inventory.stock-move:update", "inventory.cost:read"
    };
    private static final String[] STOCK_APPROVER = {"inventory.stock-move:read", "inventory.stock-move:approve"};
    private static final String[] IMPORTER = {
        "inventory.stock-move:create",
        "accounting.opening-balance:read",
        "accounting.opening-balance:create",
        "platform.import-batch:read",
        "platform.import-batch:create",
        "platform.import-batch:post"
    };
    private static final String RECONCILE = "accounting.inventory-reconciliation:read";

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    StockMoveService moves;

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
    OutboxProcessor processor;

    @Autowired
    DocumentIntegrityJob integrityJob;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MutableClock clock;

    private record Company(
            UUID tenant,
            UUID org,
            UUID branch,
            UUID uom,
            UUID raw,
            UUID goods,
            UUID k1,
            UUID k2,
            UUID kgb,
            UUID maker) {}

    @BeforeEach
    void setUp() {
        clock.setInstant(Instant.parse("2027-02-20T03:00:00Z"));
    }

    @Test
    void importedStockMatchesTheOpeningBalanceAndLaterMovesDoNotChangeThePast() throws Exception {
        Company c = company();
        load(c, "OPENING_STOCK", HEADER + """
                2027-02-01,K1,NVL,,,,,3,1000000
                2027-02-01,k2,nvl,,,,,7,500001
                2027-02-01,K1,HH,,L1,2027-12-31,,10,720000
                """);
        List<UUID> drafts = moveIds(c);
        assertThat(drafts).as("mỗi kho một phiếu nháp").hasSize(2);
        assertThat(account(reconcile(c, "2027-02-01"), "152").get("stockValue").asString())
                .as("phiếu nháp chưa vào tồn")
                .isEqualTo("0");
        drafts.forEach(id -> approveMove(c, id));

        JsonNode stockOnly = reconcile(c, "2027-02-01");
        assertThat(stockOnly.get("matched").asBoolean()).isFalse();
        assertAccount(stockOnly, "152", "1500001", "0", "1500001");
        assertAccount(stockOnly, "156", "720000", "0", "720000");
        assertThat(stockOnly.get("waitingEvents").asLong())
                .as("tồn đầu kỳ không phát sự kiện hạch toán")
                .isZero();

        postOpeningBalance(c);
        JsonNode opened = reconcile(c, "2027-02-01");
        assertThat(opened.get("matched").asBoolean()).isTrue();
        assertAccount(opened, "152", "1500001", "1500001", "0");
        assertAccount(opened, "156", "720000", "720000", "0");
        assertAccount(opened, "157", "0", "0", "0");
        // Số dư đầu kỳ không chia theo đơn vị của kho: hai đơn vị lệch ngược nhau, tài khoản vẫn khớp.
        assertThat(account(opened, "152").get("units"))
                .extracting(unit -> unit.get("difference").asString())
                .containsExactlyInAnyOrder("-500001", "500001");

        // 10/02 xuất dùng chung 1 cái NVL: 333.333; trước khi hạch toán thì lệch và có một sự kiện chờ.
        StockMove issue = postMove(
                c,
                new StockMoveService.ManualInput(
                        MoveType.OVERHEAD,
                        LocalDate.of(2027, 2, 10),
                        c.k1(),
                        null,
                        null,
                        List.of(line(c, c.raw(), "1", null, new OverheadUse("6422", c.org(), null, null, null)))));
        JsonNode waiting = reconcile(c, "2027-02-10");
        assertThat(waiting.get("matched").asBoolean()).isFalse();
        assertThat(waiting.get("waitingEvents").asLong()).isEqualTo(1);
        assertAccount(waiting, "152", "1166668", "1500001", "-333333");
        drain();
        assertThat(reconcile(c, "2027-02-10").get("matched").asBoolean()).isTrue();

        // 12/02 đảo phiếu xuất; 13/02 gửi bán 2 cái hàng hóa.
        UUID reversal = as(
                        c, c.maker(), () -> moves.reverse(issue.requireId(), LocalDate.of(2027, 2, 12), "Nhầm"), KEEPER)
                .requireId();
        approveMove(c, reversal);
        postMove(
                c,
                new StockMoveService.ManualInput(
                        MoveType.TRANSFER,
                        LocalDate.of(2027, 2, 13),
                        c.k1(),
                        c.kgb(),
                        null,
                        List.of(line(c, c.goods(), "2", "L1", null))));
        drain();

        assertBalances(c, "2027-01-31", "0", "0", "0");
        assertBalances(c, "2027-02-01", "1500001", "720000", "0");
        assertBalances(c, "2027-02-11", "1166668", "720000", "0");
        assertBalances(c, "2027-02-12", "1500001", "720000", "0");
        assertBalances(c, "2027-02-20", "1500001", "576000", "144000");

        integrityJob.run();
        assertThat(inTenant(
                        c,
                        () -> jdbc.sql("select count(*) from plt.document_integrity_issue")
                                .query(Long.class)
                                .single()))
                .isZero();

        Company other = company();
        JsonNode empty = reconcile(other, "2027-02-20");
        assertThat(empty.get("matched").asBoolean()).isTrue();
        assertAccount(empty, "152", "0", "0", "0");
        mvc.perform(get(URI).param("date", "2027-02-20").with(user(c, "accounting.journal:read")))
                .andExpect(status().isForbidden());
    }

    @Test
    void everyWrongRowIsReportedAndTheSameStockCannotBeLoadedTwice() throws Exception {
        Company c = company();
        JsonNode staged =
                body(upload(c, "OPENING_STOCK", HEADER + """
                        2027-02-01,K1,NVL,,,,,1,100
                        2027-02-15,K1,NVL2,,,,,1,100
                        2027-02-01,KHONG-CO,NVL,,,,,1,100
                        2027-02-01,KGB,NVL,,,,,1,100
                        2027-02-01,K1,KHONG-CO,,,,,1,100
                        2027-02-01,K1,DV,,,,,1,100
                        2027-02-01,K1,NVL,A-01,,,,1,100
                        2027-02-01,K1,NVL,,L1,,,1,100
                        2027-02-01,K1,HH,,,,,1,100
                        2027-02-01,K1,HH,,L9,,,1,100
                        2027-02-01,K1,SN,,S1,,,2,100
                        2027-02-01,K1,NVL,,,,,1,100
                        2027-02-01,K1,NVL2,,,,,0,100
                        2027-02-01,K1,NVL2,,,,,1,100.5
                        """, IMPORTER).andExpect(status().isCreated()));
        assertThat(staged.get("errorRows").asInt()).as("chỉ dòng đầu đúng").isEqualTo(13);

        upload(c, "OPENING_STOCK", HEADER + "2027-02-01,K1,NVL,,,,,1,100\n", "platform.import-batch:create")
                .andExpect(status().isForbidden());

        load(c, "OPENING_STOCK", HEADER + "2027-02-01,K1,NVL,,,,,1,100\n");
        assertThat(body(upload(c, "OPENING_STOCK", HEADER + "2027-02-01,K1,NVL,,,,,2,300\n", IMPORTER))
                        .get("errorRows")
                        .asInt())
                .as("đã có trên phiếu nháp")
                .isEqualTo(1);
        as(
                c,
                c.maker(),
                () -> {
                    moves.delete(moveIds(c).get(0), 0);
                    return true;
                },
                KEEPER);
        // Khác tệp đã tải ở trên: cùng nội dung thì bị chặn trùng tệp (ADR 0030).
        load(c, "OPENING_STOCK", HEADER + "2027-02-01,K1,NVL,,,,,2,301\n");
    }

    @Test
    void aWarehouseWithManyRowsIsSplitIntoSeveralMoves() throws Exception {
        Company c = company();
        StringBuilder rows = new StringBuilder(HEADER);
        for (int i = 1; i <= 501; i++) {
            rows.append("2027-02-01,K1,SN,,S").append(i).append(",,,1,1000\n");
        }
        load(c, "OPENING_STOCK", rows.toString());
        assertThat(moveIds(c)).hasSize(2);
        assertThat(inTenant(
                        c,
                        () -> jdbc.sql("select sum(amount) from inv.stock_move_line")
                                .query(BigDecimal.class)
                                .single()))
                .isEqualByComparingTo("501000");
    }

    @Test
    void theLineValueIsOnlyForOpeningStockAndExcludesTheUnitCost() throws Exception {
        Company c = company();
        String line =
                "{\"itemId\":\"" + c.raw() + "\",\"uomId\":\"" + c.uom() + "\",\"quantity\":\"3\",\"amount\":\"100\"";
        mvc.perform(postJson("/api/stock-moves", move(c, "OPENING", null, line + "}"))
                        .with(user(c, KEEPER)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.lines[0].amount").value("100"))
                .andExpect(jsonPath("$.lines[0].unitCost").value("33.3333"));
        mvc.perform(postJson("/api/stock-moves", move(c, "OPENING", null, line + ",\"unitCost\":\"33\"}"))
                        .with(user(c, KEEPER)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("MEP-INV-STOCK-MOVE-INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("lines[0].amount"));
        mvc.perform(postJson("/api/stock-moves", move(c, "TRANSFER", c.k2(), line + "}"))
                        .with(user(c, KEEPER)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errors[0].field").value("lines[0].amount"));
    }

    // ---- hỗ trợ ----

    private static String move(Company c, String type, @Nullable UUID to, String line) {
        return "{\"moveType\":\"" + type + "\",\"docDate\":\"2027-02-01\",\"warehouseId\":\"" + c.k1() + "\""
                + (to == null ? "" : ",\"toWarehouseId\":\"" + to + "\"") + ",\"lines\":[" + line + "]}";
    }

    private Company company() {
        UUID tenant = TenantFixtures.newTenant();
        UUID org = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        UUID branch = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        return AsTenantUser.callAsUser(
                tenant,
                UUID.randomUUID(),
                () -> {
                    periods.openYear(2027);
                    UUID uom = uoms.create("CAI", "Cái", 0).requireId();
                    UUID raw = item("NVL", ItemType.RAW_MATERIAL, uom, ItemTracking.NONE, false);
                    item("NVL2", ItemType.RAW_MATERIAL, uom, ItemTracking.NONE, false);
                    item("DV", ItemType.SERVICE, uom, ItemTracking.NONE, false);
                    item("SN", ItemType.MERCHANDISE, uom, ItemTracking.SERIAL, false);
                    UUID goods = item("HH", ItemType.MERCHANDISE, uom, ItemTracking.LOT, true);
                    UUID k1 = warehouse("K1", WarehouseType.STANDARD, org);
                    UUID k2 = warehouse("K2", WarehouseType.STANDARD, branch);
                    UUID kgb = warehouse("KGB", WarehouseType.CONSIGNMENT, org);
                    tx.executeWithoutResult(s -> initializers.forEach(TenantInitializer::initializeCurrentTenant));
                    return new Company(tenant, org, branch, uom, raw, goods, k1, k2, kgb, UUID.randomUUID());
                },
                "masterdata.uom:create",
                "masterdata.item:create",
                "masterdata.warehouse:create",
                "accounting.period:create");
    }

    private UUID item(String code, ItemType type, UUID uom, ItemTracking tracking, boolean expiry) {
        return items.create(code, "Mặt hàng " + code, type, null, uom, tracking, expiry, null)
                .requireId();
    }

    private UUID warehouse(String code, WarehouseType type, UUID org) {
        return warehouses.create(code, "Kho " + code, type, org, null).requireId();
    }

    private static StockMoveService.LineInput line(
            Company c, UUID item, String quantity, @Nullable String lot, @Nullable OverheadUse use) {
        return new StockMoveService.LineInput(
                null, item, c.uom(), new BigDecimal(quantity), null, null, null, lot, null, null, null, null, use);
    }

    private StockMove postMove(Company c, StockMoveService.ManualInput input) {
        return approveMove(
                c, as(c, c.maker(), () -> moves.create(input), KEEPER).requireId());
    }

    private StockMove approveMove(Company c, UUID id) {
        as(c, c.maker(), () -> moves.submit(id, null), KEEPER);
        StockMove posted = as(c, UUID.randomUUID(), () -> moves.approve(id, 1, null, null), STOCK_APPROVER);
        assertThat(posted.getStatus()).isEqualTo(DocumentStatus.POSTED);
        return posted;
    }

    private void postOpeningBalance(Company c) throws Exception {
        String base = "/api/opening-balances";
        String id = body(mvc.perform(postJson(
                                        base,
                                        "{\"orgUnitId\":\"" + c.org()
                                                + "\",\"docDate\":\"2027-02-01\",\"description\":\"Số dư đầu kỳ\"}")
                                .with(maker(c)))
                        .andExpect(status().isCreated()))
                .get("id")
                .asString();
        load(c, "OPENING_ACCOUNT", """
                account_code,debit,credit,description
                152,1500001,,
                156,720000,,
                41111,,2220001,
                """);
        String etag =
                etag(mvc.perform(postJson(base + "/" + id + "/submit", "{}").with(maker(c)))
                        .andExpect(status().isOk())
                        .andReturn());
        mvc.perform(postJson(base + "/" + id + "/approve", "{}")
                        .header("If-Match", etag)
                        .with(user(c, "accounting.opening-balance:read", "accounting.opening-balance:approve")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("POSTED"));
    }

    private ResultActions upload(Company c, String kind, String csv, String... permissions) throws Exception {
        return mvc.perform(post("/api/import-batches")
                .param("kind", kind)
                .param("fileName", kind.toLowerCase(Locale.ROOT) + ".csv")
                .contentType(MediaType.parseMediaType("text/csv"))
                .content(csv.getBytes(StandardCharsets.UTF_8))
                .with(authentication(TestPrincipals.user(c.tenant(), c.maker(), permissions))));
    }

    private void load(Company c, String kind, String csv) throws Exception {
        MvcResult staged = upload(c, kind, csv, IMPORTER)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.errorRows").value(0))
                .andReturn();
        String batch = json.readTree(staged.getResponse().getContentAsString())
                .get("id")
                .asString();
        mvc.perform(postJson("/api/import-batches/" + batch + "/commit", "{}")
                        .header("If-Match", etag(staged))
                        .with(maker(c)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMMITTED"));
    }

    private JsonNode reconcile(Company c, String date) throws Exception {
        return body(mvc.perform(get(URI).param("date", date).with(user(c, RECONCILE)))
                .andExpect(status().isOk()));
    }

    private void assertBalances(Company c, String date, String raw, String goods, String consignment) throws Exception {
        JsonNode result = reconcile(c, date);
        assertAccount(result, "152", raw, raw, "0");
        assertAccount(result, "156", goods, goods, "0");
        assertAccount(result, "157", consignment, consignment, "0");
        assertThat(result.get("matched").asBoolean()).as(date).isTrue();
    }

    private static void assertAccount(JsonNode result, String code, String stock, String ledger, String difference) {
        JsonNode account = account(result, code);
        assertThat(List.of(
                        account.get("stockValue").asString(),
                        account.get("ledgerBalance").asString(),
                        account.get("difference").asString()))
                .as(result.get("date").asString() + " " + code)
                .containsExactly(stock, ledger, difference);
    }

    private static JsonNode account(JsonNode result, String code) {
        for (JsonNode account : result.get("accounts")) {
            if (account.get("accountCode").asString().equals(code)) {
                return account;
            }
        }
        throw new AssertionError("Không có tài khoản " + code);
    }

    private List<UUID> moveIds(Company c) {
        return inTenant(
                c,
                () -> jdbc.sql("select id from inv.stock_move order by id")
                        .query(UUID.class)
                        .list());
    }

    private void drain() {
        while (processor.processBatch() > 0) {
            // xử lý hết sự kiện đang chờ
        }
    }

    private static String etag(MvcResult result) {
        return Objects.requireNonNull(result.getResponse().getHeader("ETag"));
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static RequestPostProcessor maker(Company c) {
        return authentication(TestPrincipals.user(c.tenant(), c.maker(), IMPORTER));
    }

    private static RequestPostProcessor user(Company c, String... permissions) {
        return authentication(TestPrincipals.user(c.tenant(), UUID.randomUUID(), permissions));
    }

    private static <T> T as(Company c, UUID user, Supplier<T> action, String... permissions) {
        return AsTenantUser.callAsUser(c.tenant(), user, action, permissions);
    }

    private <T> T inTenant(Company c, Supplier<T> action) {
        return Objects.requireNonNull(TenantFixtures.asTenant(c.tenant(), () -> tx.execute(status -> action.get())));
    }
}
