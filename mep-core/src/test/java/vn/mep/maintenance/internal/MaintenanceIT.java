package vn.mep.maintenance.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.hr.internal.personnel.EmployeeService;
import vn.mep.manufacturing.internal.bom.Bom;
import vn.mep.manufacturing.internal.bom.BomLineKind;
import vn.mep.manufacturing.internal.bom.BomService;
import vn.mep.manufacturing.internal.order.ProductionOrder;
import vn.mep.manufacturing.internal.order.ProductionOrderService;
import vn.mep.manufacturing.internal.routing.Routing;
import vn.mep.manufacturing.internal.routing.RoutingService;
import vn.mep.manufacturing.internal.shopfloor.OperationReport;
import vn.mep.manufacturing.internal.shopfloor.OperationReportService;
import vn.mep.manufacturing.internal.workcenter.WorkCenterService;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.item.ItemService;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.masterdata.internal.org.OrgUnitService;
import vn.mep.masterdata.internal.org.OrgUnitType;
import vn.mep.masterdata.internal.uom.UomService;
import vn.mep.masterdata.internal.warehouse.WarehouseService;
import vn.mep.platform.internal.task.TenantTaskRunner;
import vn.mep.platform.kernel.ScheduledTenantTask;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Thiết bị, kế hoạch và phiếu bảo trì (ADR 0063, thiết kế GĐ 5 lát 4 mục 2–5) qua API và việc theo lịch, theo số tính tay ở
 * {@code docs/phases/gd5/data/README.md} mục 10.1.
 */
@MepWorkerIntegrationTest
class MaintenanceIT {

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
        "maintenance.order:cancel",
        "platform.import-batch:read",
        "platform.import-batch:create",
        "platform.import-batch:post"
    };
    private static final String[] SETUP = {
        "masterdata.uom:create",
        "masterdata.item:create",
        "masterdata.org-unit:create",
        "masterdata.warehouse:create",
        "hr.employee:create",
        "manufacturing.work-center:create",
        "manufacturing.bom:create",
        "manufacturing.bom:update",
        "manufacturing.routing:create",
        "manufacturing.routing:update"
    };
    private static final String[] PRODUCTION = {
        "manufacturing.order:read",
        "manufacturing.order:create",
        "manufacturing.order:approve",
        "manufacturing.operation-report:read",
        "manufacturing.operation-report:create",
        "manufacturing.operation-report:approve"
    };

    private final UUID technician = UUID.randomUUID();
    private final AtomicInteger shift = new AtomicInteger();

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    MutableClock clock;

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
    EmployeeService employees;

    @Autowired
    WorkCenterService workCenters;

    @Autowired
    BomService boms;

    @Autowired
    RoutingService routings;

    @Autowired
    ProductionOrderService productionOrders;

    @Autowired
    OperationReportService reports;

    /** Xưởng PX1 có TT1 (hai máy M1, M2) và TT2 (một máy M3). */
    private record Company(
            UUID tenant, UUID factory, UUID workshop, UUID tt1, UUID tt2, String m1, String m2, String m3) {}

    @BeforeEach
    void beginningOfTheYear() {
        on("2027-01-02");
    }

    // ---- phiếu tới hạn, mục 10.1 ----

    @Test
    void kh1IsRaisedOnceEvenWhenTheWorkerMissedTwoNights() {
        Company c = company();
        String plan = plan(c, "KH1", c.m1(), "\"intervalDays\":30,\"leadDays\":5,\"cycleStartOn\":\"2026-12-15\"");
        assertThat(planNow(c, plan).text("nextDueOn")).isEqualTo("2027-01-14");
        night("2027-01-08");
        assertThat(orders(c, plan)).isEmpty();
        // Worker tắt đêm 09 và 10/01.
        night("2027-01-11");
        night("2027-01-11");
        List<JsonNode> raised = orders(c, plan);
        assertThat(raised).hasSize(1);
        JsonNode order = raised.getFirst();
        assertThat(order.path("dueOn").asString("")).isEqualTo("2027-01-14");
        assertThat(order.path("dueReason").asString("")).isEqualTo("DATE");
        assertThat(order.path("code").asString("")).isEqualTo("PBT-2027-000001");
        assertThat(order.path("description").asString("")).isEqualTo("Thay dầu");

        on("2027-01-20");
        assertThat(overdue(c)).as("quá hạn 14/01").isEqualTo(1);
        Reply done = complete(c, order.path("id").asString(""), "2027-01-12", null);
        assertThat(done.text("status")).as(done.body().toString()).isEqualTo("DONE");
        assertThat(overdue(c)).isZero();
        assertThat(planNow(c, plan).text("nextDueOn"))
                .as("tính từ ngày làm xong thật")
                .isEqualTo("2027-02-11");
        assertThat(planNow(c, plan).text("lastDoneOn")).isEqualTo("2027-01-12");
        night("2027-02-05");
        assertThat(orders(c, plan)).hasSize(1);
        night("2027-02-06");
        assertThat(orders(c, plan)).hasSize(2);
    }

    @Test
    void kh2CountsMachineHoursOfPostedReportsAfterTheLastService() {
        Company c = company();
        String plan = plan(
                c,
                "KH2",
                c.m3(),
                "\"intervalHours\":100,\"hourSource\":\"WORK_CENTER\",\"cycleStartOn\":\"2026-12-31\"");
        Shop shop = shop(c);
        report(shop, "2027-01-05", "30");
        report(shop, "2027-01-08", "35");
        night("2027-01-09");
        assertThat(orders(c, plan)).as("mới 65 giờ").isEmpty();
        assertThat(planNow(c, plan).text("hoursUsed")).startsWith("65");
        OperationReport third = report(shop, "2027-01-13", "38");
        night("2027-01-14");
        List<JsonNode> raised = orders(c, plan);
        assertThat(raised).hasSize(1);
        assertThat(raised.getFirst().path("dueOn").asString("")).isEqualTo("2027-01-14");
        assertThat(raised.getFirst().path("dueReason").asString("")).isEqualTo("HOURS");

        report(shop, "2027-01-15", "20");
        reverse(shop, third, "2027-01-16");
        night("2027-01-16");
        assertThat(orders(c, plan))
                .as("còn phiếu mở thì không lập thêm; phiếu báo bị đảo không rút phiếu đã lập")
                .hasSize(1);

        on("2027-01-18");
        Reply done = complete(c, raised.getFirst().path("id").asString(""), "2027-01-18", null);
        assertThat(done.text("status")).as(done.body().toString()).isEqualTo("DONE");
        on("2027-01-19");
        report(shop, "2027-01-18", "12");
        assertThat(new BigDecimal(planNow(c, plan).text("hoursUsed")))
                .as("phiếu báo ngày 18/01 nhập muộn không tính")
                .isEqualByComparingTo("0");
        report(shop, "2027-01-19", "7");
        assertThat(new BigDecimal(planNow(c, plan).text("hoursUsed"))).isEqualByComparingTo("7");
    }

    @Test
    void kh3AddsUpHoursAcrossAReplacedMeter() {
        Company c = company();
        assertThat(reading(c, c.m2(), "2026-12-10", "12000", null).status()).isEqualTo(201);
        String plan = plan(
                c,
                "KH3",
                c.m2(),
                "\"intervalDays\":90,\"intervalHours\":500,\"hourSource\":\"METER\",\"cycleStartOn\":\"2026-12-10\"");
        assertThat(planNow(c, plan).text("nextDueOn")).isEqualTo("2027-03-10");
        on("2027-01-10");
        assertThat(reading(c, c.m2(), "2027-01-06", "12300", null).status()).isEqualTo(201);
        assertThat(new BigDecimal(reading(c, c.m2(), "2027-01-10", "0", "12410").text("totalHours")))
                .isEqualByComparingTo("410");
        night("2027-01-11");
        assertThat(orders(c, plan)).isEmpty();
        on("2027-01-25");
        assertThat(new BigDecimal(reading(c, c.m2(), "2027-01-25", "95", null).text("totalHours")))
                .isEqualByComparingTo("505");
        night("2027-01-26");
        List<JsonNode> raised = orders(c, plan);
        assertThat(raised).hasSize(1);
        assertThat(raised.getFirst().path("dueReason").asString("")).isEqualTo("HOURS");

        String order = raised.getFirst().path("id").asString("");
        on("2027-01-28");
        assertThat(complete(c, order, "2027-01-28", null).error())
                .as("kế hoạch theo đồng hồ phải có chỉ số ngày làm xong")
                .startsWith("MEP-MNT-ORDER-INVALID")
                .contains("meterReading");
        assertThat(complete(c, order, "2027-01-28", "90").error()).startsWith("MEP-MNT-METER-READING-INVALID");
        assertThat(complete(c, order, "2027-01-28", "110").text("status")).isEqualTo("DONE");
        Reply after = planNow(c, plan);
        assertThat(after.text("nextDueOn")).isEqualTo("2027-04-28");
        assertThat(new BigDecimal(after.text("hoursUsed"))).isEqualByComparingTo("0");
    }

    @Test
    void cancellingSkipsThisCycle() {
        Company c = company();
        String plan = plan(c, "KH1", c.m1(), "\"intervalDays\":30,\"leadDays\":5,\"cycleStartOn\":\"2026-12-15\"");
        night("2027-01-10");
        String order = orders(c, plan).getFirst().path("id").asString("");
        String path = "/api/maintenance-orders/" + order;
        assertThat(call(c, act(path + "/cancel", orderNow(c, order), "{\"reason\":\"ngắn\"}"))
                        .status())
                .isEqualTo(400);
        on("2027-01-12");
        assertThat(call(c, act(path + "/cancel", orderNow(c, order), "{\"reason\":\"Máy nghỉ cả tháng, bỏ kỳ này\"}"))
                        .text("status"))
                .isEqualTo("CANCELLED");
        Reply now = planNow(c, plan);
        assertThat(now.text("nextDueOn")).as("12/01 cộng 30 ngày").isEqualTo("2027-02-11");
        assertThat(now.text("lastDoneOn")).isEqualTo("2026-12-15");
        night("2027-01-13");
        assertThat(orders(c, plan)).as("đêm sau phiếu không hiện lại").hasSize(1);
        assertThat(complete(c, order, "2027-01-12", null).text("code")).isEqualTo("MEP-MNT-ORDER-CLOSED");
    }

    @Test
    void twoWorkersOrAPersonAtTheSameMomentStillGiveOneOrder() {
        Company c = company();
        String plan = plan(c, "KH1", c.m1(), "\"intervalDays\":30,\"leadDays\":5,\"cycleStartOn\":\"2026-12-15\"");
        on("2027-01-10");
        AtomicInteger turn = new AtomicInteger();
        List<Concurrency.Outcome<Boolean>> outcomes = Concurrency.runTogether(3, Duration.ofSeconds(60), () -> {
            if (turn.getAndIncrement() == 0) {
                int status = call(c, postJson("/api/maintenance-orders", "{\"planId\":\"" + plan + "\"}"))
                        .status();
                return status == 201 || status == 409;
            }
            runDueOrders();
            return true;
        });
        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.value()).isTrue());
        assertThat(orders(c, plan)).hasSize(1);
        assertThat(call(c, postJson("/api/maintenance-orders", "{\"planId\":\"" + plan + "\"}"))
                        .text("code"))
                .isEqualTo("MEP-MNT-ORDER-ALREADY-OPEN");
    }

    // ---- thiết bị ----

    @Test
    void equipmentFollowsItsWorkCenter() {
        Company c = company();
        assertThat(equipment(c, "M9", c.factory(), c.tt1()).error())
                .startsWith("MEP-MNT-EQUIPMENT-INVALID")
                .contains("orgUnitId");
        assertThat(equipment(c, "m1", c.workshop(), null).text("code")).isEqualTo("MEP-MNT-CODE-TAKEN");
        assertThat(equipment(c, "XE-01", c.factory(), null).status())
                .as("xe tải không thuộc trung tâm nào")
                .isEqualTo(201);
        assertThat(planReply(
                                c,
                                "KX",
                                c.m1(),
                                "\"intervalHours\":100,\"hourSource\":\"WORK_CENTER\",\"cycleStartOn\":\"2026-12-31\"")
                        .error())
                .as("TT1 có hai máy")
                .startsWith("MEP-MNT-PLAN-INVALID")
                .contains("hourSource");
        String plan = plan(
                c,
                "KH2",
                c.m3(),
                "\"intervalHours\":100,\"hourSource\":\"WORK_CENTER\",\"cycleStartOn\":\"2026-12-31\"");
        assertThat(equipment(c, "M4", c.workshop(), c.tt2()).error())
                .as("không thêm máy thứ hai vào TT2")
                .startsWith("MEP-MNT-EQUIPMENT-INVALID")
                .contains("workCenterId");
        assertThat(change(c, c.m3(), c.workshop(), null, "ACTIVE").error())
                .as("không chuyển máy khỏi TT2 khi kế hoạch còn đếm giờ ở đó")
                .contains("workCenterId");

        Reply repair = call(
                c,
                postJson(
                        "/api/maintenance-orders",
                        "{\"equipmentId\":\"" + c.m3() + "\",\"description\":\"Kêu to khi chạy\"}"));
        assertThat(repair.text("kind")).as(repair.body().toString()).isEqualTo("REPAIR");
        assertThat(change(c, c.m3(), c.workshop(), c.tt2(), "INACTIVE").text("code"))
                .isEqualTo("MEP-MNT-EQUIPMENT-IN-USE");
        assertThat(complete(c, repair.text("id"), "2027-01-02", null).text("status"))
                .isEqualTo("DONE");
        assertThat(change(c, c.m3(), c.workshop(), c.tt2(), "INACTIVE").text("status"))
                .isEqualTo("INACTIVE");
        assertThat(planNow(c, plan).text("status"))
                .as("kế hoạch ngừng theo thiết bị")
                .isEqualTo("INACTIVE");
        assertThat(equipment(c, "M4", c.workshop(), c.tt2()).status()).isEqualTo(201);
    }

    @Test
    void theMeterNeverRunsBackwards() {
        Company c = company();
        on("2027-01-20");
        assertThat(reading(c, c.m1(), "2027-01-05", "10", "5").error()).contains("replacedFinal");
        assertThat(reading(c, c.m1(), "2027-01-05", "100", null).status()).isEqualTo(201);
        Reply last = reading(c, c.m1(), "2027-01-15", "160", null);
        assertThat(new BigDecimal(last.text("totalHours"))).isEqualByComparingTo("60");
        assertThat(reading(c, c.m1(), "2027-01-16", "159", null).error()).startsWith("MEP-MNT-METER-READING-INVALID");
        assertThat(reading(c, c.m1(), "2027-01-21", "200", null).error()).contains("readOn");
        assertThat(reading(c, c.m1(), "2027-01-04", "90", null).error()).contains("readOn");
        assertThat(reading(c, c.m1(), "2027-01-10", "161", null).error()).contains("reading");
        Reply middle = reading(c, c.m1(), "2027-01-10", "130", null);
        assertThat(new BigDecimal(middle.text("totalHours"))).isEqualByComparingTo("30");

        assertThat(voided(c, c.m1(), middle).error())
                .as("không phải dòng sau cùng")
                .contains("readingId");
        assertThat(voided(c, c.m1(), last).text("voidReason")).isNotEmpty();
        assertThat(new BigDecimal(reading(c, c.m1(), "2027-01-16", "140", null).text("totalHours")))
                .isEqualByComparingTo("40");
        assertThat(AsTenantUser.sqlState("mep_app", c.tenant(), "update mnt.meter_reading set reading = 1"))
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState("mep_app", c.tenant(), "delete from mnt.meter_reading"))
                .isEqualTo("42501");
    }

    @Test
    void aPlanNeedsAConsistentCycle() {
        Company c = company();
        String start = "\"cycleStartOn\":\"2026-12-15\"";
        assertThat(planReply(c, "K1", c.m1(), start).error()).contains("intervalDays");
        assertThat(planReply(c, "K1", c.m1(), "\"intervalHours\":10," + start).error())
                .contains("hourSource");
        assertThat(planReply(c, "K1", c.m1(), "\"intervalDays\":7,\"leadDays\":7," + start)
                        .error())
                .contains("leadDays");
        assertThat(planReply(c, "K1", c.m1(), "\"intervalHours\":10,\"hourSource\":\"METER\"," + start)
                        .error())
                .as("chưa có chỉ số nào")
                .contains("hourSource");
        assertThat(planReply(c, "K1", c.m1(), "\"intervalDays\":7,\"cycleStartOn\":\"2027-01-03\"")
                        .error())
                .contains("cycleStartOn");
        Reply inspection = planReply(c, "K1", c.m1(), "\"intervalDays\":365,\"nextDueOn\":\"2027-03-01\"," + start);
        assertThat(inspection.text("nextDueOn")).as("hạn kiểm định đặt tay").isEqualTo("2027-03-01");
        String path = "/api/maintenance-plans/" + inspection.text("id");
        String changed =
                "{\"status\":\"ACTIVE\",\"content\":{\"name\":\"Kiểm định\",\"workContent\":\"Mời đơn vị kiểm định\","
                        + "\"intervalDays\":30," + start + "}}";
        assertThat(call(c, ifMatch(put(path), inspection, changed)).text("nextDueOn"))
                .isEqualTo("2027-01-14");
        assertThat(call(c, ifMatch(put(path), inspection, changed)).text("code"))
                .isEqualTo("MEP-API-CONFLICT");
    }

    @Test
    void writesAreCheckedByPermissionScopeAndTenant() {
        Company c = company();
        String body = "{\"code\":\"M8\",\"content\":{\"name\":\"Máy\",\"orgUnitId\":\"" + c.workshop() + "\"}}";
        assertThat(reply(postJson("/api/equipment", body)
                                .with(authentication(
                                        TestPrincipals.user(c.tenant(), technician, "maintenance.equipment:read"))))
                        .status())
                .isEqualTo(403);
        Company other = company();
        assertThat(call(other, get("/api/equipment/" + c.m1())).status()).isEqualTo(404);
        assertThat(AsTenantUser.count("mep_app", other.tenant(), "select count(*) from mnt.equipment"))
                .isEqualTo(3);
        assertThat(AsTenantUser.sqlState("mep_app", c.tenant(), "delete from mnt.equipment"))
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState("mep_app", c.tenant(), "delete from mnt.maintenance_order"))
                .isEqualTo("42501");
    }

    @Test
    void equipmentAndPlansAreImported() {
        Company c = company();
        String header = "code,name,org_unit_code,work_center_code,fixed_asset_code,serial_no,in_service_on\n";
        assertThat(upload(
                                c,
                                "EQUIPMENT",
                                header + "M10,Máy mài,PX1,TT1,,SN-1,2026-01-15\nm10,Trùng,PX1,,,,\n"
                                        + "M11,Sai xưởng,NM,TT1,,,\nM12,Không có thẻ,PX1,,TSCD-99,,\n")
                        .body()
                        .path("errorRows")
                        .asInt())
                .isEqualTo(3);
        load(c, "EQUIPMENT", header + "M10,Máy mài,PX1,TT1,,SN-1,2026-01-15\n");
        String plans = "code,name,equipment_code,work_content,interval_days,interval_hours,hour_source,lead_days,"
                + "estimated_hours,last_done_on,next_due_on\n";
        assertThat(upload(
                                c,
                                "MAINTENANCE_PLAN",
                                plans + "P1,Tháng,M99,Tra dầu,30,,,5,2,2026-12-15,\n"
                                        + "P2,Giờ,M10,Tra dầu,,100,ĐỒNG HỒ,,,2026-12-15,\n"
                                        + "P3,Tuần,M10,Tra dầu,7,,,9,,2026-12-15,\n")
                        .body()
                        .path("errorRows")
                        .asInt())
                .isEqualTo(3);
        load(c, "MAINTENANCE_PLAN", plans + "P1,Tháng,m10,Tra dầu,30,,,5,2,2026-12-15,\n");
        Reply loaded = call(c, get("/api/maintenance-plans"));
        assertThat(loaded.body().path("items")).hasSize(1);
        assertThat(loaded.body().path("items").get(0).path("nextDueOn").asString(""))
                .isEqualTo("2027-01-14");
    }

    // ---- dựng dữ liệu ----

    private Company company() {
        UUID tenant = TenantFixtures.newTenant();
        UUID root = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        Company bare = AsTenantUser.call(
                tenant,
                () -> {
                    UUID factory = orgUnits.create("NM", "Nhà máy", OrgUnitType.FACTORY, root, null, null, null)
                            .requireId();
                    UUID workshop = orgUnits.create(
                                    "PX1", "Phân xưởng 1", OrgUnitType.WORKSHOP, factory, null, null, null)
                            .requireId();
                    UUID tt1 = workCenters.create("TT1", "Tiện", workshop).requireId();
                    UUID tt2 = workCenters.create("TT2", "Phay", workshop).requireId();
                    return new Company(tenant, factory, workshop, tt1, tt2, "", "", "");
                },
                SETUP);
        return new Company(
                tenant,
                bare.factory(),
                bare.workshop(),
                bare.tt1(),
                bare.tt2(),
                created(equipment(bare, "M1", bare.workshop(), bare.tt1())),
                created(equipment(bare, "M2", bare.workshop(), bare.tt1())),
                created(equipment(bare, "M3", bare.workshop(), bare.tt2())));
    }

    private Reply equipment(Company c, String code, UUID orgUnit, @Nullable UUID center) {
        return call(
                c,
                postJson("/api/equipment", "{\"code\":\"" + code + "\",\"content\":" + machine(orgUnit, center) + "}"));
    }

    private Reply change(Company c, String id, UUID orgUnit, @Nullable UUID center, String status) {
        String path = "/api/equipment/" + id;
        return call(
                c,
                ifMatch(
                        put(path),
                        call(c, get(path)),
                        "{\"status\":\"" + status + "\",\"content\":" + machine(orgUnit, center) + "}"));
    }

    private static String machine(UUID orgUnit, @Nullable UUID center) {
        return "{\"name\":\"Máy\",\"orgUnitId\":\"" + orgUnit + "\",\"workCenterId\":"
                + (center == null ? "null" : "\"" + center + "\"") + "}";
    }

    private Reply reading(Company c, String equipment, String on, String reading, @Nullable String replacedFinal) {
        return call(
                c,
                postJson(
                        "/api/equipment/" + equipment + "/meter-readings",
                        "{\"readOn\":\"" + on + "\",\"reading\":" + reading + ",\"replacedFinal\":" + replacedFinal
                                + "}"));
    }

    private Reply voided(Company c, String equipment, Reply reading) {
        return call(
                c,
                postJson(
                        "/api/equipment/" + equipment + "/meter-readings/" + reading.text("id") + "/void",
                        "{\"reason\":\"Gõ nhầm chỉ số của máy khác\"}"));
    }

    private Reply planReply(Company c, String code, String equipment, String cycle) {
        return call(
                c,
                postJson(
                        "/api/maintenance-plans",
                        "{\"code\":\"" + code + "\",\"equipmentId\":\"" + equipment
                                + "\",\"content\":{\"name\":\"Bảo dưỡng\",\"workContent\":\"Thay dầu\"," + cycle
                                + "}}"));
    }

    private String plan(Company c, String code, String equipment, String cycle) {
        return created(planReply(c, code, equipment, cycle));
    }

    private Reply planNow(Company c, String id) {
        return call(c, get("/api/maintenance-plans/" + id));
    }

    private Reply orderNow(Company c, String id) {
        return call(c, get("/api/maintenance-orders/" + id));
    }

    private List<JsonNode> orders(Company c, String plan) {
        List<JsonNode> found = new ArrayList<>();
        call(c, get("/api/maintenance-orders").param("planId", plan))
                .body()
                .path("items")
                .forEach(found::add);
        return found;
    }

    private int overdue(Company c) {
        return call(c, get("/api/maintenance-orders").param("overdue", "true"))
                .body()
                .path("items")
                .size();
    }

    private Reply complete(Company c, String order, String on, @Nullable String meter) {
        return call(
                c,
                act(
                        "/api/maintenance-orders/" + order + "/complete",
                        orderNow(c, order),
                        "{\"doneOn\":\"" + on + "\",\"workDone\":\"Đã thay dầu\",\"laborHours\":2.5,\"meterReading\":"
                                + meter + "}"));
    }

    private void on(String day) {
        clock.setInstant(LocalDate.parse(day).atTime(10, 0).atZone(VIETNAM).toInstant());
    }

    /** 00:15 của ngày {@code day}, giờ chạy của việc lập phiếu. */
    private void night(String day) {
        Instant at = LocalDate.parse(day).atTime(0, 15).atZone(VIETNAM).toInstant();
        clock.setInstant(at);
        runDueOrders();
    }

    private void runDueOrders() {
        tasks.run(scheduled.stream()
                .filter(task -> task.name().equals("maintenance-due-orders"))
                .findFirst()
                .orElseThrow());
    }

    // ---- phiếu báo công đoạn của TT2 ----

    private record Shop(UUID tenant, UUID workshop, UUID worker, UUID operation) {}

    private Shop shop(Company c) {
        on("2027-01-02");
        LocalDate start = LocalDate.of(2027, 1, 1);
        UUID foreman = UUID.randomUUID();
        ProductionOrderService.OrderContent content = AsTenantUser.call(
                c.tenant(),
                () -> {
                    UUID piece = uoms.create("CAI", "Cái", 0).requireId();
                    UUID wood = items.create(
                                    "GO", "Gỗ", ItemType.RAW_MATERIAL, null, piece, ItemTracking.NONE, false, null)
                            .requireId();
                    UUID chair = items.create(
                                    "G", "Ghế", ItemType.FINISHED_GOOD, null, piece, ItemTracking.NONE, false, null)
                            .requireId();
                    UUID warehouse = warehouses
                            .create("K", "Kho", WarehouseType.STANDARD, c.factory(), null)
                            .requireId();
                    Bom bom = boms.create(
                            chair,
                            new BomService.Content(
                                    start,
                                    BigDecimal.ONE,
                                    List.of(new BomService.LineInput(
                                            BomLineKind.MATERIAL, wood, piece, BigDecimal.ONE, null, null))));
                    boms.activate(bom.requireId(), Objects.requireNonNull(bom.getVersion()));
                    Routing routing = routings.create(
                            chair,
                            new RoutingService.Content(
                                    start,
                                    List.of(new RoutingService.OperationInput(
                                            "Phay", c.tt2(), null, null, BigDecimal.TEN))));
                    routings.activate(routing.requireId(), Objects.requireNonNull(routing.getVersion()));
                    return new ProductionOrderService.OrderContent(
                            c.workshop(),
                            start,
                            chair,
                            BigDecimal.valueOf(1000),
                            warehouse,
                            warehouse,
                            start,
                            LocalDate.of(2027, 3, 31),
                            "Lệnh thử",
                            null,
                            null);
                },
                SETUP);
        ProductionOrder submitted = AsTenantUser.callAsUser(
                c.tenant(),
                foreman,
                () -> productionOrders.submit(productionOrders.create(content).requireId(), null),
                PRODUCTION);
        UUID operation = AsTenantUser.call(
                c.tenant(),
                () -> productionOrders
                        .approve(submitted.requireId(), Objects.requireNonNull(submitted.getVersion()), null, null)
                        .order()
                        .sortedOperations()
                        .getFirst()
                        .requireId(),
                PRODUCTION);
        UUID worker = AsTenantUser.call(
                c.tenant(),
                () -> employees.create("NV1", "Nguyễn An", c.workshop()).requireId(),
                SETUP);
        return new Shop(c.tenant(), c.workshop(), worker, operation);
    }

    private OperationReport report(Shop shop, String day, String machineHours) {
        LocalDate date = LocalDate.parse(day);
        if (LocalDate.now(clock).isBefore(date)) {
            on(day);
        }
        OperationReport submitted = AsTenantUser.call(
                shop.tenant(),
                () -> reports.submit(
                        reports.create(new OperationReportService.ReportContent(
                                        shop.workshop(),
                                        date,
                                        "C" + shift.incrementAndGet(),
                                        null,
                                        List.of(new OperationReportService.LineInput(
                                                shop.operation(),
                                                shop.worker(),
                                                new BigDecimal(machineHours),
                                                BigDecimal.ONE,
                                                BigDecimal.ONE,
                                                BigDecimal.ZERO))))
                                .requireId(),
                        null),
                PRODUCTION);
        return approve(shop, submitted);
    }

    private void reverse(Shop shop, OperationReport original, String day) {
        on(day);
        approve(
                shop,
                AsTenantUser.call(
                        shop.tenant(),
                        () -> reports.submit(
                                reports.reverse(original.requireId(), LocalDate.parse(day), "Báo nhầm giờ máy")
                                        .requireId(),
                                null),
                        PRODUCTION));
    }

    private OperationReport approve(Shop shop, OperationReport submitted) {
        return AsTenantUser.call(
                shop.tenant(),
                () -> reports.approve(
                        submitted.requireId(), Objects.requireNonNull(submitted.getVersion()), null, null),
                PRODUCTION);
    }

    // ---- gọi API ----

    private void load(Company c, String kind, String csv) {
        Reply batch = upload(c, kind, csv);
        assertThat(batch.body().path("errorRows").asInt(-1))
                .as(batch.body().toString())
                .isZero();
        assertThat(call(c, act("/api/import-batches/" + batch.text("id") + "/commit", batch, "{}"))
                        .text("status"))
                .isEqualTo("COMMITTED");
    }

    private Reply upload(Company c, String kind, String csv) {
        return call(
                c,
                post("/api/import-batches")
                        .param("kind", kind)
                        .param("fileName", "tep.csv")
                        .contentType(MediaType.parseMediaType("text/csv"))
                        .content(csv.getBytes(StandardCharsets.UTF_8)));
    }

    private static String created(Reply reply) {
        assertThat(reply.status()).as(reply.body().toString()).isEqualTo(201);
        return reply.text("id");
    }

    private static MockHttpServletRequestBuilder act(String path, Reply seen, String body) {
        return postJson(path, body).header("If-Match", Objects.requireNonNull(seen.etag(), seen.body()::toString));
    }

    private static MockHttpServletRequestBuilder ifMatch(
            MockHttpServletRequestBuilder request, Reply seen, String body) {
        return request.header("If-Match", Objects.requireNonNull(seen.etag()))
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

    private Reply call(Company c, MockHttpServletRequestBuilder request) {
        return reply(request.with(authentication(TestPrincipals.user(c.tenant(), technician, TECHNICIAN))));
    }

    private Reply reply(MockHttpServletRequestBuilder request) {
        try {
            MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
            String body = response.getContentAsString(StandardCharsets.UTF_8);
            return new Reply(
                    response.getStatus(), json.readTree(body.isEmpty() ? "{}" : body), response.getHeader("ETag"));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
