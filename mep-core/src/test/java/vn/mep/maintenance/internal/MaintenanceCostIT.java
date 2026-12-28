package vn.mep.maintenance.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.accounting.internal.gl.FiscalPeriodService;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.MasterDataKind;
import vn.mep.masterdata.MasterDataUsage;
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.item.ItemService;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.masterdata.internal.org.OrgUnitService;
import vn.mep.masterdata.internal.org.OrgUnitType;
import vn.mep.masterdata.internal.partner.SupplierService;
import vn.mep.masterdata.internal.uom.UomService;
import vn.mep.masterdata.internal.warehouse.WarehouseService;
import vn.mep.platform.internal.outbox.OutboxProcessor;
import vn.mep.platform.internal.task.TenantTaskRunner;
import vn.mep.platform.kernel.ScheduledTenantTask;
import vn.mep.platform.kernel.TenantInitializer;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Phụ tùng, dịch vụ thuê ngoài và chi phí của phiếu bảo trì (thiết kế GĐ 5 lát 4 mục 6) qua API thật, theo số tính tay ở
 * {@code docs/phases/gd5/data/README.md} mục 10.2: chi phí của máy bằng phát sinh 627 trên sổ cái.
 */
@MepWorkerIntegrationTest
class MaintenanceCostIT {

    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");

    private static final String[] TECHNICIAN = {
        "maintenance.equipment:read",
        "maintenance.equipment:create",
        "maintenance.equipment:update",
        "maintenance.plan:read",
        "maintenance.plan:create",
        "maintenance.plan:update",
        "maintenance.order:read",
        "maintenance.order:create",
        "maintenance.order:update",
        "maintenance.order:cancel"
    };
    private static final String[] KEEPER = {
        "inventory.stock-move:read", "inventory.stock-move:create", "inventory.stock-move:update"
    };
    private static final String[] CHIEF_KEEPER = {"inventory.stock-move:read", "inventory.stock-move:approve"};
    private static final String[] COST = {"maintenance.order:read", "inventory.cost:read"};
    private static final String[] ACCOUNTANT = {"purchasing.supplier-invoice:read", "purchasing.supplier-invoice:create"
    };
    private static final String[] CHIEF_ACCOUNTANT = {
        "purchasing.supplier-invoice:read", "purchasing.supplier-invoice:approve"
    };
    private static final String[] MASTER = {
        "masterdata.uom:create",
        "masterdata.item:create",
        "masterdata.item:read",
        "masterdata.item:update",
        "masterdata.org-unit:create",
        "masterdata.warehouse:create",
        "masterdata.warehouse:read",
        "masterdata.warehouse:update",
        "masterdata.supplier:create",
        "accounting.period:create"
    };

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    MutableClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MaintenanceMasterDataUsage usage;

    @Autowired
    TenantTaskRunner tasks;

    @Autowired
    List<ScheduledTenantTask> scheduled;

    @Autowired
    OrgUnitService orgUnits;

    @Autowired
    UomService uoms;

    @Autowired
    ItemService items;

    @Autowired
    WarehouseService warehouses;

    @Autowired
    SupplierService suppliers;

    @Autowired
    FiscalPeriodService periods;

    @Autowired
    List<TenantInitializer> initializers;

    @Autowired
    OutboxProcessor processor;

    private record Company(
            UUID tenant,
            UUID factory,
            UUID workshop,
            UUID warehouse,
            UUID piece,
            UUID litre,
            UUID bearing,
            UUID oil,
            UUID wrench,
            UUID goods,
            UUID supplier,
            String machine) {}

    @BeforeEach
    void january() {
        on("2027-01-04");
    }

    @Test
    void theCostOfAMachineEqualsTheLedger() {
        Company c = company();
        // Kế hoạch KH1: 4 lít dầu, kho K.
        Reply plan = technician(
                c,
                postJson(
                        "/api/maintenance-plans",
                        "{\"code\":\"KH1\",\"equipmentId\":\"" + c.machine()
                                + "\",\"content\":{\"name\":\"Bảo dưỡng\",\"workContent\":\"Thay dầu\",\"intervalDays\":30,"
                                + "\"leadDays\":5,\"cycleStartOn\":\"2026-12-15\"}}"));
        String planParts = "/api/maintenance-plans/" + plan.text("id") + "/parts";
        Reply saved = technician(c, ifMatch(put(planParts), plan, parts(c, part(c.oil(), "4", null))));
        assertThat(saved.status()).as(saved.body().toString()).isEqualTo(200);
        assertThat(saved.etag()).as("đổi phụ tùng là đổi kế hoạch").isNotEqualTo(plan.etag());
        assertThat(technician(c, ifMatch(put(planParts), plan, parts(c))).text("code"))
                .isEqualTo("MEP-API-CONFLICT");

        // Phiếu sửa chữa: xuất 3 vòng bi, đảo, xuất lại 2, một bộ cờ lê.
        String repair = repair(c);
        putParts(c, repair, part(c.bearing(), "3", null), part(c.wrench(), "1", null));
        Reply first = issue(c, repair, line(c, repair, c.bearing(), "3"));
        assertThat(first.body()
                        .path("lines")
                        .get(0)
                        .path("overhead")
                        .path("expenseAccount")
                        .asString(""))
                .as("vật liệu ở phân xưởng gợi ý 6272")
                .isEqualTo("6272");
        assertThat(first.body()
                        .path("lines")
                        .get(0)
                        .path("overhead")
                        .path("orgUnitId")
                        .asString(""))
                .isEqualTo(c.workshop().toString());
        post(c, first);
        assertThat(cost(c, repair)).isEqualTo("360000/0/360000");
        assertThat(technician(c, putRequest(c, repair, part(c.bearing(), "2", null)))
                        .error())
                .as("đã xuất 3 thì không giảm xuống 2")
                .startsWith("MEP-MNT-PARTS-INVALID")
                .contains("parts[0].quantity");
        reverse(c, first);
        assertThat(cost(c, repair)).isEqualTo("0/0/0");
        putParts(c, repair, part(c.bearing(), "2", null), part(c.wrench(), "1", null));
        Reply second = issue(c, repair, null);
        assertThat(second.body().path("lines"))
                .as("không nêu dòng thì lấy mọi phần còn lại")
                .hasSize(2);
        assertThat(second.body()
                        .path("lines")
                        .get(1)
                        .path("overhead")
                        .path("expenseAccount")
                        .asString(""))
                .as("công cụ gợi ý 6273")
                .isEqualTo("6273");
        post(c, second);
        assertThat(cost(c, repair)).isEqualTo("590000/0/590000");

        // Hoàn thành rồi hóa đơn mới về.
        on("2027-01-10");
        complete(c, repair, "2027-01-09");
        String invoice = serviceInvoice(c, "1500000");
        Reply attached = attach(c, repair, invoice, 1);
        assertThat(attached.status()).as(attached.body().toString()).isEqualTo(201);
        assertThat(attached.body().path("amount").isNull())
                .as("nhân viên bảo trì không xem được số tiền")
                .isTrue();
        assertThat(cost(c, repair)).isEqualTo("590000/1500000/2090000");

        // Phiếu định kỳ mang sẵn 4 lít dầu.
        runDueOrders();
        String periodic = technician(c, get("/api/maintenance-orders").param("planId", plan.text("id")))
                .body()
                .path("items")
                .get(0)
                .path("id")
                .asString("");
        assertThat(technician(c, get("/api/maintenance-orders/" + periodic + "/parts"))
                        .body()
                        .path("parts")
                        .get(0)
                        .path("itemId")
                        .asString(""))
                .isEqualTo(c.oil().toString());
        post(c, issue(c, periodic, null));
        assertThat(cost(c, periodic)).isEqualTo("200000/0/200000");

        // Báo cáo bảo trì của tháng ra đúng số trên phiếu; người không xem được giá vốn thì trống.
        String report = "/api/reports/maintenance?from=2027-01-01&to=2027-01-31";
        JsonNode machine = call(c, UUID.randomUUID(), get(report), "reporting.production:read", "inventory.cost:read")
                .body()
                .path("rows")
                .path("items")
                .get(0);
        assertThat(machine.path("code").asString("")).isEqualTo("M1");
        assertThat(machine.path("amounts").path("partsCost").asString("")).isEqualTo("790000");
        assertThat(machine.path("amounts").path("serviceCost").asString("")).isEqualTo("1500000");
        assertThat(machine.path("amounts").path("totalCost").asString("")).isEqualTo("2290000");
        assertThat(call(c, UUID.randomUUID(), get(report), "reporting.production:read")
                        .body()
                        .path("total")
                        .path("totalCost")
                        .isNull())
                .isTrue();

        processor.processBatch();
        processor.processBatch();
        Map<String, BigDecimal> ledger = expenses(c);
        assertThat(ledger).containsOnlyKeys("6272", "6273", "6277");
        assertThat(ledger.get("6272")).isEqualByComparingTo("440000");
        assertThat(ledger.get("6273")).isEqualByComparingTo("350000");
        assertThat(ledger.get("6277")).isEqualByComparingTo("1500000");
        assertThat(ledger.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add))
                .as("2.090.000 cộng 200.000")
                .isEqualByComparingTo("2290000");
    }

    @Test
    void onlyTheListedPartsCanBeIssued() {
        Company c = company();
        String order = repair(c);
        assertThat(keeper(c, fromSource(order, null)).text("code"))
                .as("chưa có danh sách")
                .isEqualTo("MEP-MNT-PARTS-INVALID");
        assertThat(technician(c, putRequest(c, order, part(c.goods(), "1", null), part(c.oil(), "1", "242")))
                        .error())
                .contains("parts[0].itemId", "parts[1].expenseAccountCode");
        assertThat(technician(
                                c,
                                ifMatch(
                                        put("/api/maintenance-orders/" + order + "/parts"),
                                        order(c, order),
                                        "{\"parts\":[" + part(c.oil(), "1", null) + "]}"))
                        .error())
                .contains("warehouseId");
        putParts(c, order, part(c.bearing(), "3", "6427"));
        String half = line(c, order, c.bearing(), "2");
        assertThat(keeper(c, fromSource(order, line(c, order, c.bearing(), "4")))
                        .error())
                .as("vượt danh sách ngay lúc lập")
                .contains("lines[0].quantity");
        assertThat(keeper(c, fromSource(order, half.replace("}", ",\"expenseAccountCode\":\"6272\"}")))
                        .error())
                .as("nêu tài khoản mà thiếu đơn vị thì không âm thầm dùng tài khoản gợi ý")
                .contains("lines[0].expenseAccountCode");

        // Hai phiếu, mỗi phiếu 2 cái, cùng trình được vì chưa phiếu nào ghi sổ; chỉ một phiếu duyệt được.
        Reply one = submit(c, issue(c, order, half));
        Reply two = submit(c, issue(c, order, half));
        AtomicInteger turn = new AtomicInteger();
        List<Concurrency.Outcome<String>> outcomes = Concurrency.runTogether(2, Duration.ofSeconds(60), () -> {
            Reply reply = approve(c, turn.getAndIncrement() == 0 ? one : two);
            return reply.status() == 200 ? "OK" : reply.text("code");
        });
        assertThat(outcomes)
                .extracting(Concurrency.Outcome::value)
                .containsExactlyInAnyOrder("OK", "MEP-MNT-PARTS-EXCEEDED");
        assertThat(cost(c, order)).isEqualTo("240000/0/240000");
    }

    @Test
    void anOrderClosesOnlyWithoutLooseEnds() {
        Company c = company();
        String order = repair(c);
        putParts(c, order, part(c.bearing(), "3", null));
        Reply draft = issue(c, order, line(c, order, c.bearing(), "1"));
        assertThat(close(c, order, "complete", "2027-01-04").text("code")).isEqualTo("MEP-MNT-ORDER-IN-USE");
        assertThat(cancel(c, order).text("code")).isEqualTo("MEP-MNT-ORDER-IN-USE");
        post(c, draft);
        assertThat(cancel(c, order).text("code"))
                .as("đã xuất phụ tùng thì không hủy")
                .isEqualTo("MEP-MNT-ORDER-IN-USE");
        complete(c, order, "2027-01-04");
        assertThat(keeper(c, fromSource(order, null)).text("code")).isEqualTo("MEP-MNT-ORDER-CLOSED");
        reverse(c, draft);
        assertThat(cost(c, order))
                .as("phiếu đã hoàn thành vẫn đảo được phiếu xuất")
                .isEqualTo("0/0/0");
        assertThat(AsTenantUser.count("mep_app", c.tenant(), "select count(*) from mnt.order_part_issue"))
                .isEqualTo(2);

        String cancelled = repair(c);
        putParts(c, cancelled, part(c.bearing(), "1", null));
        Reply waiting = submit(c, issue(c, cancelled, null));
        returnToDraft(c, waiting);
        assertThat(cancel(c, cancelled).text("code")).isEqualTo("MEP-MNT-ORDER-IN-USE");
        String path = "/api/stock-moves/" + waiting.text("id");
        assertThat(keeper(
                                c,
                                delete(path)
                                        .header(
                                                "If-Match",
                                                Objects.requireNonNull(
                                                        keeper(c, get(path)).etag())))
                        .status())
                .isEqualTo(204);
        assertThat(cancel(c, cancelled).text("status")).isEqualTo("CANCELLED");
        assertThat(keeper(c, fromSource(cancelled, null)).text("code")).isEqualTo("MEP-MNT-ORDER-CLOSED");
    }

    @Test
    void anInvoiceLineBelongsToOneOrder() {
        Company c = company();
        String first = repair(c);
        String second = repair(c);
        String waiting = invoiceDraft(c, "900000");
        assertThat(attach(c, first, "HDMV-2027-999999", 1).error())
                .startsWith("MEP-MNT-SERVICE-INVALID")
                .contains("invoiceDocNo");
        String unposted = approveInvoice(c, waiting);
        assertThat(attach(c, first, unposted, 1).error())
                .as("đã duyệt nhưng chưa ghi sổ")
                .startsWith("MEP-MNT-SERVICE-INVALID");
        processor.processBatch();
        Reply attached = attach(c, first, unposted, 1);
        assertThat(attached.status()).as(attached.body().toString()).isEqualTo(201);
        assertThat(attach(c, second, unposted, 1).text("code")).isEqualTo("MEP-MNT-SERVICE-TAKEN");
        assertThat(attach(c, second, unposted, 2).text("code")).isEqualTo("MEP-MNT-SERVICE-INVALID");
        assertThat(cancel(c, first).text("code")).isEqualTo("MEP-MNT-ORDER-IN-USE");

        String remove = "/api/maintenance-orders/" + first + "/services/" + attached.text("id") + "/remove";
        assertThat(technician(c, postJson(remove, "{\"reason\":\"Gắn nhầm phiếu của máy khác\"}"))
                        .text("removeReason"))
                .isNotEmpty();
        assertThat(technician(c, postJson(remove, "{\"reason\":\"Gắn nhầm phiếu của máy khác\"}"))
                        .text("code"))
                .isEqualTo("MEP-MNT-SERVICE-INVALID");
        assertThat(attach(c, second, unposted, 1).status()).isEqualTo(201);
        String disposal = approveInvoice(c, invoiceDraft(c, "3000000", "811"));
        processor.processBatch();
        assertThat(attach(c, second, disposal, 1).error())
                .as("chi phí thanh lý tài sản không phải chi phí bảo trì")
                .startsWith("MEP-MNT-SERVICE-INVALID")
                .contains("811");
        assertThat(cost(c, first)).isEqualTo("0/0/0");
        assertThat(cost(c, second)).isEqualTo("0/900000/900000");
        assertThat(AsTenantUser.sqlState("mep_app", c.tenant(), "update mnt.order_service set amount = 1"))
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState("mep_app", c.tenant(), "delete from mnt.order_service"))
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState("mep_app", c.tenant(), "update mnt.order_part_issue set amount = 1"))
                .isEqualTo("42501");
    }

    @Test
    void anInvoiceAttachedToAnOrderIsNotReversedAndAReversedOneIsNotAttached() {
        Company c = company();
        String order = repair(c);
        String path = invoiceDraft(c, "10000000");
        String docNo = approveInvoice(c, path);
        processor.processBatch();
        Reply attached = attach(c, order, docNo, 1);
        assertThat(attached.status()).as(attached.body().toString()).isEqualTo(201);

        Reply refused = reverseInvoice(c, path);
        assertThat(refused.text("code")).isEqualTo("MEP-PUR-NOT-REVERSIBLE");
        assertThat(refused.text("detail")).contains("Dòng 1", order(c, order).text("code"), "gỡ khỏi phiếu bảo trì");
        technician(
                c,
                postJson(
                        "/api/maintenance-orders/" + order + "/services/" + attached.text("id") + "/remove",
                        "{\"reason\":\"Hóa đơn sắp bị đảo\"}"));

        // Người duyệt phiếu đảo và người gắn dịch vụ cùng bấm: chỉ một bên xong.
        Reply reversal = reverseInvoice(c, path);
        assertThat(reversal.status()).as(reversal.body().toString()).isEqualTo(201);
        String reversalPath = "/api/supplier-invoices/" + reversal.text("id");
        assertThat(call(c, keeper, postJson(reversalPath + "/submit", "{}"), ACCOUNTANT)
                        .status())
                .isEqualTo(200);
        String etag = Objects.requireNonNull(
                call(c, chiefKeeper, get(reversalPath), CHIEF_ACCOUNTANT).etag());
        AtomicInteger turn = new AtomicInteger();
        List<String> outcomes = Concurrency.runTogether(2, Duration.ofSeconds(60), () -> {
                    boolean approves = turn.getAndIncrement() == 0;
                    Reply reply = approves
                            ? call(
                                    c,
                                    chiefKeeper,
                                    postJson(reversalPath + "/approve", "{}").header("If-Match", etag),
                                    CHIEF_ACCOUNTANT)
                            : attach(c, order, docNo, 1);
                    return reply.status() < 300 ? approves ? "Đảo" : "Gắn" : reply.text("code");
                })
                .stream()
                .map(outcome -> Objects.requireNonNull(outcome.value()))
                .sorted()
                .toList();
        assertThat(outcomes).isIn(List.of("MEP-MNT-SERVICE-INVALID", "Đảo"), List.of("Gắn", "MEP-PUR-NOT-REVERSIBLE"));
        if (outcomes.contains("Đảo")) {
            assertThat(attach(c, order, docNo, 1).error()).contains("đã bị đảo");
            processor.processBatch();
            assertThat(expenses(c).get("6277")).isEqualByComparingTo("0");
        }
    }

    @Test
    void aMachineWhoseAssetWasWrittenOffIsListedForItsKeeper() {
        Company c = company();
        LocalDate day = LocalDate.now(clock);
        String invoice = "/api/supplier-invoices/" + assetInvoice(c, day).text("id");
        approveInvoice(c, invoice);
        processor.processBatch();
        UUID card = onlyAssetCard(c);
        String content =
                "{\"name\":\"Máy phay\",\"orgUnitId\":\"" + c.workshop() + "\",\"fixedAssetId\":\"" + card + "\"}";
        Reply machine = technician(c, postJson("/api/equipment", "{\"code\":\"M2\",\"content\":" + content + "}"));
        assertThat(machine.text("fixedAssetState")).isEqualTo("ACTIVE");
        assertThat(technician(c, get("/api/equipment?assetWrittenOff=true"))
                        .body()
                        .path("items"))
                .isEmpty();

        Reply disposal = scrap(c, day, card);
        assertThat(disposal.status()).as(disposal.body().toString()).isEqualTo(201);
        String path = "/api/asset-disposals/" + disposal.text("id");
        Reply waiting = call(c, keeper, postJson(path + "/submit", "{}"), "accounting.asset-disposal:create");
        Reply posted = call(
                c,
                chiefKeeper,
                postJson(path + "/approve", "{}").header("If-Match", Objects.requireNonNull(waiting.etag())),
                "accounting.asset-disposal:approve");
        assertThat(posted.text("status")).as(posted.body().toString()).isEqualTo("POSTED");

        // Chỉ báo, không tự ngừng thiết bị; thẻ không gắn được cho máy khác.
        Reply listed = technician(c, get("/api/equipment?assetWrittenOff=true"));
        assertThat(listed.body().path("items")).hasSize(1);
        assertThat(listed.body().path("items").get(0).path("code").asString()).isEqualTo("M2");
        assertThat(listed.body().path("items").get(0).path("fixedAssetState").asString())
                .isEqualTo("DISPOSED");
        assertThat(technician(c, get("/api/equipment/" + machine.text("id"))).text("status"))
                .isEqualTo("ACTIVE");
        assertThat(technician(c, postJson("/api/equipment", "{\"code\":\"M3\",\"content\":" + content + "}"))
                        .error())
                .contains("fixedAssetId", "đã ghi giảm");
        assertThat(reverseInvoice(c, invoice).error()).contains("đã ghi giảm");
    }

    @Test
    void anAssetIsEitherWrittenOffOrCancelledWithItsInvoiceNeverBoth() {
        Company c = company();
        LocalDate day = LocalDate.now(clock);
        String invoice = "/api/supplier-invoices/" + assetInvoice(c, day).text("id");
        approveInvoice(c, invoice);
        processor.processBatch();
        UUID card = onlyAssetCard(c);
        String path = "/api/asset-disposals/" + scrap(c, day, card).text("id");
        String etag = Objects.requireNonNull(
                call(c, keeper, postJson(path + "/submit", "{}"), "accounting.asset-disposal:create")
                        .etag());
        // Phiếu đảo đã duyệt, bút toán đảo còn chờ ở outbox.
        approveInvoice(c, "/api/supplier-invoices/" + reverseInvoice(c, invoice).text("id"));

        AtomicInteger turn = new AtomicInteger();
        List<Concurrency.Outcome<String>> outcomes = Concurrency.runTogether(2, Duration.ofSeconds(60), () -> {
            if (turn.getAndIncrement() == 0) {
                processor.processBatch();
                return "";
            }
            return call(
                            c,
                            chiefKeeper,
                            postJson(path + "/approve", "{}").header("If-Match", etag),
                            "accounting.asset-disposal:approve")
                    .text("status");
        });
        assertThat(outcomes).allMatch(Concurrency.Outcome::isSuccess);
        boolean disposed = outcomes.stream().anyMatch(outcome -> "POSTED".equals(outcome.value()));
        assertThat(inTenantOne(c, "select status from acc.fixed_asset")).isEqualTo(disposed ? "DISPOSED" : "CANCELLED");
        assertThat(inTenantOne(c, "select status from acc.posting_event where event_code = 'FA-ACQ-REV'"))
                .isEqualTo(disposed ? "ERROR" : "POSTED");
        assertThat(inTenantOne(
                        c, "select sum(debit - credit)::text from acc.journal_line where account_code like '211%'"))
                .isEqualTo("0");
    }

    private String inTenantOne(Company c, String sql) {
        return Objects.requireNonNull(AsTenantUser.call(
                c.tenant(),
                () -> tx.execute(s -> jdbc.sql(sql).query(String.class).single())));
    }

    @Test
    void aMachineKeepsTheCardOfAReversedInvoiceButANewOneCannotTakeIt() {
        Company c = company();
        LocalDate day = LocalDate.now(clock);
        Reply draft = assetInvoice(c, day);
        String invoice = "/api/supplier-invoices/" + draft.text("id");
        approveInvoice(c, invoice);
        processor.processBatch();
        UUID card = onlyAssetCard(c);
        String content =
                "{\"name\":\"Máy phay\",\"orgUnitId\":\"" + c.workshop() + "\",\"fixedAssetId\":\"" + card + "\"}";
        Reply machine = technician(c, postJson("/api/equipment", "{\"code\":\"M2\",\"content\":" + content + "}"));
        assertThat(machine.status()).as(machine.body().toString()).isEqualTo(201);

        approveInvoice(c, "/api/supplier-invoices/" + reverseInvoice(c, invoice).text("id"));
        processor.processBatch();
        assertThat(technician(c, postJson("/api/equipment", "{\"code\":\"M3\",\"content\":" + content + "}"))
                        .error())
                .contains("fixedAssetId", "đã hủy");
        String uri = "/api/equipment/" + machine.text("id");
        Reply kept = technician(
                c,
                ifMatch(
                        put(uri),
                        technician(c, get(uri)),
                        "{\"content\":" + content.replace("Máy phay", "Máy phay cũ") + ",\"status\":\"ACTIVE\"}"));
        assertThat(kept.status()).as(kept.body().toString()).isEqualTo(200);
        assertThat(kept.text("fixedAssetId")).isEqualTo(card.toString());
    }

    private Reply scrap(Company c, LocalDate day, UUID card) {
        return call(
                c,
                keeper,
                postJson(
                        "/api/asset-disposals",
                        "{\"orgUnitId\":\"" + c.factory() + "\",\"docDate\":\"" + day
                                + "\",\"kind\":\"SCRAP\",\"reason\":\"Máy hỏng không sửa được\",\"minutesNo\":\"BB-1\","
                                + "\"minutesDate\":\"" + day + "\",\"lines\":[{\"fixedAssetId\":\"" + card + "\"}]}"),
                "accounting.asset-disposal:create");
    }

    private Reply assetInvoice(Company c, LocalDate day) {
        return call(
                c,
                keeper,
                postJson(
                        "/api/supplier-invoices",
                        "{\"kind\":\"ASSET\",\"orgUnitId\":\"" + c.factory() + "\",\"docDate\":\"" + day
                                + "\",\"supplierId\":\"" + c.supplier() + "\",\"invoiceNo\":\"TS-1\",\"invoiceDate\":\""
                                + day + "\",\"description\":\"Mua máy\",\"assetLines\":[{\"assetName\":\"Máy phay\","
                                + "\"assetOrgUnitId\":\"" + c.workshop() + "\",\"assetAccount\":\"211\","
                                + "\"accumulatedAccount\":\"2141\",\"expenseAccount\":\"6274\",\"usefulLifeMonths\":60,"
                                + "\"inServiceDate\":\"" + day
                                + "\",\"amount\":\"120000000\",\"vatCategory\":\"STANDARD\"}]}"),
                ACCOUNTANT);
    }

    private UUID onlyAssetCard(Company c) {
        return Objects.requireNonNull(AsTenantUser.call(
                c.tenant(),
                () -> tx.execute(s -> jdbc.sql("select id from acc.fixed_asset")
                        .query(UUID.class)
                        .single())));
    }

    private Reply reverseInvoice(Company c, String path) {
        return call(c, keeper, postJson(path + "/reverse", "{\"reason\":\"Nhập nhầm hóa đơn\"}"), ACCOUNTANT);
    }

    @Test
    void partsKeepTheirItemAndWarehouseInUseAndTheCapitalDocumentIsOnlyANote() {
        Company c = company();
        String order = repair(c);
        putParts(c, order, part(c.oil(), "1", null));
        assertThat(usages(c, MasterDataKind.ITEM, c.oil())).hasSize(1);
        assertThat(usages(c, MasterDataKind.ITEM, c.bearing())).isEmpty();
        assertThat(usages(c, MasterDataKind.WAREHOUSE, c.warehouse())).hasSize(1);
        complete(c, order, "2027-01-04");
        assertThat(usages(c, MasterDataKind.ITEM, c.oil())).isEmpty();
        assertThat(usages(c, MasterDataKind.WAREHOUSE, c.warehouse())).isEmpty();
        Reply noted = technician(
                c,
                ifMatch(
                        put("/api/maintenance-orders/" + order + "/capital-document"),
                        order(c, order),
                        "{\"docNo\":\"CPCPB-2027-000001\"}"));
        assertThat(noted.text("capitalDocNo")).as(noted.body().toString()).isEqualTo("CPCPB-2027-000001");
        assertThat(noted.body().path("cost").isNull())
                .as("thiếu quyền xem giá vốn")
                .isTrue();
        assertThat(cost(c, order)).isEqualTo("0/0/0");
        Company other = company();
        assertThat(technician(other, get("/api/maintenance-orders/" + order + "/parts"))
                        .status())
                .isEqualTo(404);
        assertThat(keeper(other, fromSource(order, null)).status()).isEqualTo(404);
    }

    // ---- phiếu bảo trì ----

    private String repair(Company c) {
        Reply reply = technician(
                c,
                postJson(
                        "/api/maintenance-orders",
                        "{\"equipmentId\":\"" + c.machine() + "\",\"description\":\"Trục kêu to\"}"));
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(201);
        return reply.text("id");
    }

    private Reply order(Company c, String id) {
        return technician(c, get("/api/maintenance-orders/" + id));
    }

    private static String part(UUID item, String quantity, @Nullable String account) {
        return "{\"itemId\":\"" + item + "\",\"quantity\":\"" + quantity + "\""
                + (account == null ? "" : ",\"expenseAccountCode\":\"" + account + "\"") + "}";
    }

    private static String parts(Company c, String... parts) {
        return "{\"warehouseId\":\"" + c.warehouse() + "\",\"parts\":[" + String.join(",", parts) + "]}";
    }

    private MockHttpServletRequestBuilder putRequest(Company c, String order, String... parts) {
        return ifMatch(put("/api/maintenance-orders/" + order + "/parts"), order(c, order), parts(c, parts));
    }

    private void putParts(Company c, String order, String... parts) {
        Reply reply = technician(c, putRequest(c, order, parts));
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(200);
        assertThat(reply.body().path("parts")).hasSize(parts.length);
        assertThat(order(c, order).etag()).isEqualTo(reply.etag());
    }

    /** Dòng phiếu xuất trỏ dòng phụ tùng của mặt hàng {@code item}. */
    private String line(Company c, String order, UUID item, String quantity) {
        for (JsonNode part : technician(c, get("/api/maintenance-orders/" + order + "/parts"))
                .body()
                .path("parts")) {
            if (part.path("itemId").asString("").equals(item.toString())) {
                return "{\"sourceLineId\":\"" + part.path("id").asString("") + "\",\"quantity\":\"" + quantity + "\"}";
            }
        }
        throw new AssertionError("Phiếu không có phụ tùng " + item);
    }

    private Reply close(Company c, String order, String action, String day) {
        return technician(
                c,
                postJson(
                                "/api/maintenance-orders/" + order + "/" + action,
                                "{\"doneOn\":\"" + day + "\",\"workDone\":\"Đã thay\"}")
                        .header(
                                "If-Match",
                                Objects.requireNonNull(order(c, order).etag())));
    }

    private void complete(Company c, String order, String day) {
        Reply reply = close(c, order, "complete", day);
        assertThat(reply.text("status")).as(reply.body().toString()).isEqualTo("DONE");
    }

    private Reply cancel(Company c, String order) {
        return technician(
                c,
                postJson("/api/maintenance-orders/" + order + "/cancel", "{\"reason\":\"Lập nhầm máy, không làm nữa\"}")
                        .header(
                                "If-Match",
                                Objects.requireNonNull(order(c, order).etag())));
    }

    private Reply attach(Company c, String order, String docNo, int lineNo) {
        return technician(
                c,
                postJson(
                        "/api/maintenance-orders/" + order + "/services",
                        "{\"invoiceDocNo\":\"" + docNo + "\",\"invoiceLineNo\":" + lineNo + "}"));
    }

    /** Phụ tùng/dịch vụ/tổng như người xem được giá vốn thấy. */
    private String cost(Company c, String order) {
        JsonNode cost = call(c, UUID.randomUUID(), get("/api/maintenance-orders/" + order), COST)
                .body()
                .path("cost");
        return cost.path("parts").asString("") + "/" + cost.path("services").asString("") + "/"
                + cost.path("total").asString("");
    }

    private void runDueOrders() {
        tasks.run(scheduled.stream()
                .filter(task -> task.name().equals("maintenance-due-orders"))
                .findFirst()
                .orElseThrow());
    }

    // ---- phiếu kho ----

    private final UUID keeper = UUID.randomUUID();
    private final UUID chiefKeeper = UUID.randomUUID();
    private final UUID technician = UUID.randomUUID();

    private MockHttpServletRequestBuilder fromSource(String order, @Nullable String line) {
        return postJson(
                "/api/stock-moves/from-source",
                "{\"sourceDocType\":\"MAINTENANCE_ORDER\",\"sourceDocId\":\"" + order + "\",\"docDate\":\""
                        + LocalDate.now(clock) + "\",\"lines\":" + (line == null ? "null" : "[" + line + "]") + "}");
    }

    private Reply issue(Company c, String order, @Nullable String line) {
        Reply reply = keeper(c, fromSource(order, line));
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(201);
        assertThat(reply.text("moveType")).isEqualTo("OVERHEAD");
        return reply;
    }

    private Reply submit(Company c, Reply move) {
        Reply reply = keeper(c, postJson("/api/stock-moves/" + move.text("id") + "/submit", "{}"));
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(200);
        return reply;
    }

    private Reply approve(Company c, Reply move) {
        String path = "/api/stock-moves/" + move.text("id");
        return chief(
                c,
                postJson(path + "/approve", "{}")
                        .header(
                                "If-Match",
                                Objects.requireNonNull(chief(c, get(path)).etag())));
    }

    private void post(Company c, Reply move) {
        submit(c, move);
        Reply reply = approve(c, move);
        assertThat(reply.text("status")).as(reply.body().toString()).isEqualTo("POSTED");
    }

    private void returnToDraft(Company c, Reply move) {
        String path = "/api/stock-moves/" + move.text("id");
        Reply reply = chief(
                c,
                postJson(path + "/return", "{\"comment\":\"Chưa cần xuất\"}")
                        .header(
                                "If-Match",
                                Objects.requireNonNull(chief(c, get(path)).etag())));
        assertThat(reply.text("status")).as(reply.body().toString()).isEqualTo("DRAFT");
    }

    private void reverse(Company c, Reply move) {
        Reply reversal = keeper(
                c, postJson("/api/stock-moves/" + move.text("id") + "/reverse", "{\"note\":\"Xuất nhầm số lượng\"}"));
        assertThat(reversal.status()).as(reversal.body().toString()).isEqualTo(201);
        post(c, reversal);
    }

    // ---- hóa đơn dịch vụ ----

    private String invoiceDraft(Company c, String amount) {
        return invoiceDraft(c, amount, "6277");
    }

    private String invoiceDraft(Company c, String amount, String account) {
        LocalDate day = LocalDate.now(clock);
        Reply draft = call(
                c,
                keeper,
                postJson(
                        "/api/supplier-invoices",
                        "{\"kind\":\"SERVICE\",\"orgUnitId\":\"" + c.factory() + "\",\"docDate\":\"" + day
                                + "\",\"supplierId\":\"" + c.supplier() + "\",\"invoiceNo\":\"DV-" + amount
                                + "\",\"invoiceDate\":\"" + day
                                + "\",\"description\":\"Sửa máy tiện\",\"serviceLines\":["
                                + "{\"description\":\"Công sửa trục\",\"expenseAccount\":\"" + account
                                + "\",\"expenseOrgUnitId\":\""
                                + c.workshop() + "\",\"amount\":\"" + amount + "\",\"vatCategory\":\"STANDARD\"}]}"),
                ACCOUNTANT);
        assertThat(draft.status()).as(draft.body().toString()).isEqualTo(201);
        return "/api/supplier-invoices/" + draft.text("id");
    }

    /** Duyệt, trả số chứng từ; chưa ghi sổ cho tới khi worker chạy. */
    private String approveInvoice(Company c, String path) {
        assertThat(call(c, keeper, postJson(path + "/submit", "{}"), ACCOUNTANT).status())
                .isEqualTo(200);
        Reply seen = call(c, chiefKeeper, get(path), CHIEF_ACCOUNTANT);
        Reply approved = call(
                c,
                chiefKeeper,
                postJson(path + "/approve", "{}").header("If-Match", Objects.requireNonNull(seen.etag())),
                CHIEF_ACCOUNTANT);
        assertThat(approved.text("status")).as(approved.body().toString()).isEqualTo("APPROVED");
        return approved.text("docNo");
    }

    private String serviceInvoice(Company c, String amount) {
        String docNo = approveInvoice(c, invoiceDraft(c, amount));
        processor.processBatch();
        return docNo;
    }

    // ---- sổ cái ----

    private Map<String, BigDecimal> expenses(Company c) {
        Map<String, BigDecimal> byAccount = new TreeMap<>();
        AsTenantUser.call(
                c.tenant(),
                () -> Objects.requireNonNull(tx.execute(s -> {
                    jdbc.sql(
                                    "select account_code, sum(debit - credit) as net from acc.journal_line where account_code like '6%'"
                                            + " group by account_code")
                            .query((rs, row) -> byAccount.put(rs.getString("account_code"), rs.getBigDecimal("net")))
                            .list();
                    return true;
                })));
        return byAccount;
    }

    // ---- dựng dữ liệu ----

    private Company company() {
        UUID tenant = TenantFixtures.newTenant();
        UUID root = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        Company bare = AsTenantUser.callAsUser(
                tenant,
                UUID.randomUUID(),
                () -> {
                    periods.openYear(2027);
                    UUID factory = orgUnits.create("NM", "Nhà máy", OrgUnitType.FACTORY, root, null, null, null)
                            .requireId();
                    UUID workshop = orgUnits.create(
                                    "PX1", "Phân xưởng 1", OrgUnitType.WORKSHOP, factory, null, null, null)
                            .requireId();
                    UUID piece = uoms.create("CAI", "Cái", 0).requireId();
                    UUID litre = uoms.create("LIT", "Lít", 1).requireId();
                    UUID warehouse = warehouses
                            .create("K", "Kho", WarehouseType.STANDARD, factory, null)
                            .requireId();
                    UUID supplier = suppliers
                            .create("NCC", "Cơ khí Bình An", null, null, 30, null)
                            .requireId();
                    tx.executeWithoutResult(s -> initializers.forEach(TenantInitializer::initializeCurrentTenant));
                    return new Company(
                            tenant,
                            factory,
                            workshop,
                            warehouse,
                            piece,
                            litre,
                            item("VB", ItemType.RAW_MATERIAL, piece),
                            item("DAU", ItemType.RAW_MATERIAL, litre),
                            item("CL", ItemType.TOOL, piece),
                            item("HH", ItemType.MERCHANDISE, piece),
                            supplier,
                            "");
                },
                MASTER);
        AsTenantUser.callAsUser(
                tenant, UUID.randomUUID(), () -> suppliers.approve(bare.supplier(), 0), "masterdata.supplier:approve");
        Reply opening = keeper(
                bare,
                postJson(
                        "/api/stock-moves",
                        "{\"moveType\":\"OPENING\",\"docDate\":\"" + LocalDate.now(clock) + "\",\"warehouseId\":\""
                                + bare.warehouse() + "\",\"lines\":["
                                + stock(bare.bearing(), bare.piece(), "10", "120000") + ","
                                + stock(bare.oil(), bare.litre(), "20", "50000") + ","
                                + stock(bare.wrench(), bare.piece(), "1", "350000") + "]}"));
        assertThat(opening.status()).as(opening.body().toString()).isEqualTo(201);
        post(bare, opening);
        Reply machine = technician(
                bare,
                postJson(
                        "/api/equipment",
                        "{\"code\":\"M1\",\"content\":{\"name\":\"Máy tiện\",\"orgUnitId\":\"" + bare.workshop()
                                + "\"}}"));
        assertThat(machine.status()).as(machine.body().toString()).isEqualTo(201);
        return new Company(
                tenant,
                bare.factory(),
                bare.workshop(),
                bare.warehouse(),
                bare.piece(),
                bare.litre(),
                bare.bearing(),
                bare.oil(),
                bare.wrench(),
                bare.goods(),
                bare.supplier(),
                machine.text("id"));
    }

    private static String stock(UUID item, UUID uom, String quantity, String unitCost) {
        return "{\"itemId\":\"" + item + "\",\"uomId\":\"" + uom + "\",\"quantity\":\"" + quantity
                + "\",\"unitCost\":\"" + unitCost + "\"}";
    }

    private UUID item(String code, ItemType type, UUID uom) {
        return items.create(code, "Mặt hàng " + code, type, null, uom, ItemTracking.NONE, false, null)
                .requireId();
    }

    private List<String> usages(Company c, MasterDataKind kind, UUID id) {
        return AsTenantUser.call(
                c.tenant(),
                () -> Objects.requireNonNull(
                        tx.execute(s -> usage.usages(kind, id, MasterDataUsage.UsageCheck.DEACTIVATE))));
    }

    private void on(String day) {
        clock.setInstant(LocalDate.parse(day).atTime(10, 0).atZone(VIETNAM).toInstant());
    }

    // ---- gọi API ----

    private static MockHttpServletRequestBuilder ifMatch(
            MockHttpServletRequestBuilder request, Reply seen, String body) {
        return request.header("If-Match", Objects.requireNonNull(seen.etag(), seen.body()::toString))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private record Reply(
            int status, JsonNode body, @Nullable String etag) {

        String text(String field) {
            return body.path(field).asString("");
        }

        String error() {
            return text("code") + " " + body.path("errors");
        }
    }

    private Reply technician(Company c, MockHttpServletRequestBuilder request) {
        return call(c, technician, request, TECHNICIAN);
    }

    private Reply keeper(Company c, MockHttpServletRequestBuilder request) {
        return call(c, keeper, request, KEEPER);
    }

    private Reply chief(Company c, MockHttpServletRequestBuilder request) {
        return call(c, chiefKeeper, request, CHIEF_KEEPER);
    }

    private Reply call(Company c, UUID user, MockHttpServletRequestBuilder request, String... permissions) {
        try {
            MockHttpServletResponse response = mvc.perform(
                            request.with(authentication(TestPrincipals.user(c.tenant(), user, permissions))))
                    .andReturn()
                    .getResponse();
            String body = response.getContentAsString(StandardCharsets.UTF_8);
            return new Reply(
                    response.getStatus(), json.readTree(body.isEmpty() ? "{}" : body), response.getHeader("ETag"));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
