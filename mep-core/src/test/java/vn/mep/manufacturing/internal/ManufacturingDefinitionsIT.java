package vn.mep.manufacturing.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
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
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.internal.item.ItemService;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.masterdata.internal.item.UomConversionService;
import vn.mep.masterdata.internal.org.OrgUnitService;
import vn.mep.masterdata.internal.org.OrgUnitType;
import vn.mep.masterdata.internal.uom.UomService;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Định mức sản xuất (GĐ 3 lát 0, thiết kế GĐ 3 mục 4) qua API thật: trung tâm công việc, phiên bản BOM và quy trình theo ngày hiệu lực, nội
 * dung khóa khi đưa vào dùng, vòng BOM bị chặn cả khi hai người đưa vào dùng cùng lúc, thông số hoạch định, giá kế hoạch chỉ thêm, mẫu nhập.
 */
@MepWorkerIntegrationTest
class ManufacturingDefinitionsIT {

    private static final String[] MASTER = {
        "masterdata.uom:create",
        "masterdata.item:create",
        "masterdata.uom-conversion:create",
        "masterdata.item:update",
        "masterdata.item:read",
        "masterdata.org-unit:create"
    };
    private static final String[] PLANNER = {
        "manufacturing.work-center:read",
        "manufacturing.work-center:create",
        "manufacturing.work-center:update",
        "manufacturing.bom:read",
        "manufacturing.bom:create",
        "manufacturing.bom:update",
        "manufacturing.routing:read",
        "manufacturing.routing:create",
        "manufacturing.routing:update",
        "manufacturing.plan:read",
        "manufacturing.plan:create",
        "manufacturing.plan:update",
        "platform.import-batch:read",
        "platform.import-batch:create",
        "platform.import-batch:post"
    };
    private static final String[] COSTING = {"manufacturing.planned-cost:read", "manufacturing.planned-cost:create"};
    private static final String BOM_HEADER = "product_code,effective_from,output_quantity,kind,item_code,uom_code,"
            + "quantity,scrap_percent,estimated_unit_value\n";
    private static final String ROUTING_HEADER =
            "product_code,effective_from,op_no,op_name,work_center_code,machine_hours,labor_hours,piece_rate\n";

    @Autowired
    UomService uoms;

    @Autowired
    UomConversionService conversions;

    @Autowired
    ItemService items;

    @Autowired
    OrgUnitService orgUnits;

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    MutableClock clock;

    private record Factory(
            UUID tenant,
            UUID user,
            UUID factory,
            UUID workshop,
            UUID kg,
            UUID bag,
            UUID piece,
            UUID raw,
            UUID scrap,
            UUID semi,
            UUID semi2,
            UUID product,
            UUID service) {}

    private record Reply(
            int status, JsonNode body, @Nullable String etag) {

        String code() {
            return body.path("code").asString("");
        }

        String text(String field) {
            return body.path(field).asString("");
        }

        UUID id() {
            return UUID.fromString(text("id"));
        }

        List<String> fields() {
            List<String> fields = new ArrayList<>();
            body.path("errors").forEach(error -> fields.add(error.path("field").asString("")));
            return fields;
        }
    }

    @BeforeEach
    void setUp() {
        clock.setInstant(Instant.parse("2026-06-15T03:00:00Z"));
    }

    @Test
    void aWorkCenterBelongsToAWorkshopAndStaysWhileARoutingUsesIt() {
        Factory f = factory();
        Reply wrongUnit = workCenter(f, "CAT", f.factory());
        assertThat(wrongUnit.code()).isEqualTo("MEP-MFG-WORK-CENTER-INVALID");
        assertThat(wrongUnit.fields()).containsExactly("orgUnitId");
        Reply center = workCenter(f, "CAT", f.workshop());
        assertThat(center.status()).as(center.body().toString()).isEqualTo(201);
        assertThat(workCenter(f, "cat", f.workshop()).code())
                .as("mã không phân biệt hoa thường")
                .isEqualTo("MEP-MFG-WORK-CENTER-CODE-TAKEN");

        Reply draft = routing(f, f.product(), "2026-01-01", operation("Cắt", center.id()));
        assertThat(draft.status()).as(draft.body().toString()).isEqualTo(201);
        Reply active = act(f, "routings", draft, "activate");
        assertThat(active.text("status")).isEqualTo("ACTIVE");
        String stop = "{\"name\":\"Máy cắt\",\"status\":\"INACTIVE\"}";
        assertThat(edit(f, "/api/work-centers/" + center.id(), center.etag(), stop)
                        .code())
                .isEqualTo("MEP-MFG-WORK-CENTER-IN-USE");

        assertThat(act(f, "routings", active, "deactivate").text("status")).isEqualTo("INACTIVE");
        assertThat(edit(f, "/api/work-centers/" + center.id(), center.etag(), stop)
                        .text("status"))
                .isEqualTo("INACTIVE");
        Reply stopped = routing(f, f.product(), "2026-02-01", operation("Cắt", center.id()));
        assertThat(stopped.code()).isEqualTo("MEP-MFG-ROUTING-INVALID");
        assertThat(stopped.fields()).containsExactly("operations[0].workCenterId");
    }

    @Test
    void aRoutingNumbersItsOperationsInOrder() {
        Factory f = factory();
        UUID center = workCenter(f, "HAN", f.workshop()).id();
        Reply draft = routing(f, f.semi(), "2026-01-01", operation("Cắt", center), operation("Hàn", center));
        Reply edited = edit(
                f,
                "/api/routings/" + draft.id(),
                draft.etag(),
                "{\"effectiveFrom\":\"2026-01-01\",\"operations\":[" + operation("Hàn", center) + "]}");
        assertThat(edited.status()).as(edited.body().toString()).isEqualTo(200);
        JsonNode operations = edited.body().path("operations");
        assertThat(operations.size()).isEqualTo(1);
        assertThat(operations.path(0).path("opNo").asInt()).isEqualTo(1);
        assertThat(operations.path(0).path("name").asString("")).isEqualTo("Hàn");
        assertThat(operations.path(0).path("laborHours").asString("")).isEqualTo("0.2500");
        assertThat(operations.path(0).path("machineHours").asString(""))
                .as("trống là 0")
                .isEqualTo("0.0000");
        assertThat(edited.etag()).as("sửa công đoạn phải đổi ETag").isNotEqualTo(draft.etag());
        assertThat(edit(
                                f,
                                "/api/routings/" + draft.id(),
                                draft.etag(),
                                "{\"effectiveFrom\":\"2026-01-01\",\"operations\":[" + operation("Cắt", center) + "]}")
                        .code())
                .isEqualTo("MEP-API-CONFLICT");
        assertThat(routing(f, f.semi(), "2026-01-01").fields()).containsExactly("operations");
    }

    @Test
    void theEffectiveBomIsTheLatestActiveVersionNotAfterTheDate() {
        Factory f = factory();
        Reply first = bom(f, f.product(), "2026-01-01", material(f.raw(), f.bag(), "2", "2.5"));
        assertThat(first.status()).as(first.body().toString()).isEqualTo(201);
        JsonNode line = first.body().path("lines").path(0);
        assertThat(line.path("baseQuantity").asString("")).as("2 bao × 25 kg").isEqualTo("50.0000");
        assertThat(line.path("scrapPercent").asString("")).isEqualTo("2.5000");
        assertThat(effective(f, f.product(), "2026-06-01").code())
                .as("bản nháp chưa có hiệu lực")
                .isEqualTo("MEP-API-NOT-FOUND");
        Reply firstActive = act(f, "boms", first, "activate");
        assertThat(firstActive.text("status")).as(firstActive.body().toString()).isEqualTo("ACTIVE");

        Reply second =
                call(f, postJson("/api/boms/" + first.id() + "/copy", "{\"effectiveFrom\":\"2026-03-01\"}"), PLANNER);
        assertThat(second.status()).isEqualTo(201);
        assertThat(second.body().path("versionNo").asInt()).isEqualTo(2);
        assertThat(second.text("status")).isEqualTo("DRAFT");
        assertThat(second.body().path("lines").size()).isEqualTo(1);
        Reply secondActive = act(f, "boms", second, "activate");

        assertThat(effective(f, f.product(), "2025-12-31").code()).isEqualTo("MEP-API-NOT-FOUND");
        assertThat(effective(f, f.product(), "2026-02-28").id()).isEqualTo(first.id());
        assertThat(effective(f, f.product(), "2026-03-01").id()).isEqualTo(second.id());

        Reply sameDay =
                call(f, postJson("/api/boms/" + first.id() + "/copy", "{\"effectiveFrom\":\"2026-03-01\"}"), PLANNER);
        assertThat(act(f, "boms", sameDay, "activate").code()).isEqualTo("MEP-MFG-EFFECTIVE-DATE-TAKEN");

        assertThat(act(f, "boms", secondActive, "deactivate").text("status")).isEqualTo("INACTIVE");
        assertThat(effective(f, f.product(), "2026-03-01").id())
                .as("ngừng bản sau thì bản trước hiệu lực trở lại")
                .isEqualTo(first.id());
        assertThat(act(f, "boms", sameDay, "activate").text("status"))
                .as("ngày hiệu lực đã trống")
                .isEqualTo("ACTIVE");
    }

    @Test
    void theContentOfAnActivatedBomIsLockedAndOnlyDraftsAreDeleted() {
        Factory f = factory();
        Reply draft = bom(f, f.product(), "2026-01-01", material(f.raw(), f.kg(), "4", "0"));
        Reply active = act(f, "boms", draft, "activate");
        assertThat(edit(
                                f,
                                "/api/boms/" + draft.id(),
                                active.etag(),
                                bomBody("2026-01-01", material(f.raw(), f.kg(), "5", "0")))
                        .code())
                .isEqualTo("MEP-MFG-VERSION-INVALID-STATE");
        assertThat(remove(f, "/api/boms/" + draft.id(), active.etag()).code())
                .isEqualTo("MEP-MFG-VERSION-INVALID-STATE");
        assertThat(act(f, "boms", active, "activate").code()).isEqualTo("MEP-MFG-VERSION-INVALID-STATE");

        Reply other = bom(f, f.product(), "2026-05-01", material(f.raw(), f.kg(), "4", "0"));
        assertThat(remove(f, "/api/boms/" + other.id(), null).status()).isEqualTo(428);
        assertThat(remove(f, "/api/boms/" + other.id(), other.etag()).status()).isEqualTo(204);
        assertThat(call(f, get("/api/boms/" + other.id()), PLANNER).status()).isEqualTo(404);
    }

    @Test
    void aBomRejectsWrongItemsUnitsAndScrapLines() {
        Factory f = factory();
        assertThat(bom(f, f.raw(), "2026-01-01", material(f.scrap(), f.kg(), "1", "0"))
                        .fields())
                .as("nguyên vật liệu không làm ra được")
                .containsExactly("itemId");
        Reply reply = bom(
                f,
                f.product(),
                "2026-01-01",
                material(f.raw(), f.piece(), "1", "0"),
                material(f.product(), f.piece(), "1", "0"),
                material(f.service(), f.piece(), "1", "0"),
                material(f.semi(), f.piece(), "0", "0"),
                material(f.semi(), f.piece(), "1", "101"),
                scrap(f.scrap(), f.kg(), "0.5", "null"));
        assertThat(reply.code()).isEqualTo("MEP-MFG-BOM-INVALID");
        assertThat(reply.fields())
                .contains(
                        "lines[0].uomId",
                        "lines[1].itemId",
                        "lines[2].itemId",
                        "lines[3].quantity",
                        "lines[4].itemId",
                        "lines[4].scrapPercent",
                        "lines[5].estimatedUnitValue");
        assertThat(bom(f, f.product(), "2026-01-01", scrap(f.scrap(), f.kg(), "0.5", "\"3000\""))
                        .fields())
                .as("cần ít nhất một dòng vật tư")
                .containsExactly("lines");
        Reply good = bom(
                f,
                f.product(),
                "2026-01-01",
                material(f.raw(), f.kg(), "4", "0"),
                scrap(f.scrap(), f.kg(), "0.5", "\"3000\""));
        assertThat(good.status()).as(good.body().toString()).isEqualTo(201);
        assertThat(good.body().path("lines").path(1).path("estimatedUnitValue").asString(""))
                .isEqualTo("3000.0000");
    }

    @Test
    void aCycleThroughLowerLevelsIsRefusedButScrapDoesNotCount() {
        Factory f = factory();
        activeBom(f, f.product(), material(f.semi(), f.piece(), "1", "0"));
        activeBom(f, f.semi(), material(f.semi2(), f.piece(), "1", "0"));
        Reply closing = bom(f, f.semi2(), "2026-01-01", material(f.product(), f.piece(), "1", "0"));
        assertThat(closing.status()).as("bản nháp chưa kiểm vòng").isEqualTo(201);
        assertThat(act(f, "boms", closing, "activate").code()).isEqualTo("MEP-MFG-BOM-CYCLE");
        Reply reclaimed = bom(
                f,
                f.semi2(),
                "2026-01-01",
                material(f.raw(), f.kg(), "1", "0"),
                scrap(f.product(), f.piece(), "1", "\"3000\""));
        assertThat(act(f, "boms", reclaimed, "activate").text("status"))
                .as("phế liệu thu hồi không phải vật tư")
                .isEqualTo("ACTIVE");
    }

    @Test
    void twoPeopleActivatingTheHalvesOfACycleAtOnceCannotBothWin() {
        Factory f = factory();
        for (int round = 0; round < 3; round++) {
            String day = "2026-0" + (round + 1) + "-01";
            Reply a = bom(f, f.semi(), day, material(f.semi2(), f.piece(), "1", "0"));
            Reply b = bom(f, f.semi2(), day, material(f.semi(), f.piece(), "1", "0"));
            Queue<Reply> drafts = new ConcurrentLinkedQueue<>(List.of(a, b));
            List<Concurrency.Outcome<Reply>> outcomes = Concurrency.runTogether(
                    2, Duration.ofSeconds(30), () -> act(f, "boms", Objects.requireNonNull(drafts.poll()), "activate"));
            List<Reply> replies = outcomes.stream()
                    .map(outcome -> Objects.requireNonNull(outcome.value(), () -> String.valueOf(outcome.error())))
                    .toList();
            assertThat(replies)
                    .extracting(reply -> reply.status() == 200 ? "ACTIVE" : reply.code())
                    .containsExactlyInAnyOrder("ACTIVE", "MEP-MFG-BOM-CYCLE");
            Reply winner = replies.stream()
                    .filter(reply -> reply.status() == 200)
                    .findFirst()
                    .orElseThrow();
            act(f, "boms", winner, "deactivate");
        }
    }

    @Test
    void anItemOnAnActiveBomCannotBeRetired() {
        Factory f = factory();
        Reply active = activeBom(f, f.product(), material(f.raw(), f.kg(), "4", "0"));
        for (UUID item : List.of(f.raw(), f.product())) {
            assertThat(retire(f, item).code()).isEqualTo("MEP-MD-IN-USE");
        }
        act(f, "boms", active, "deactivate");
        assertThat(retire(f, f.raw()).status()).isEqualTo(200);
        Reply copy =
                call(f, postJson("/api/boms/" + active.id() + "/copy", "{\"effectiveFrom\":\"2026-07-01\"}"), PLANNER);
        assertThat(act(f, "boms", copy, "activate").fields())
                .as("vật tư ngừng dùng từ lúc lập nháp thì không đưa vào dùng được")
                .containsExactly("lines[0].itemId");
    }

    @Test
    void eachItemHasOneRowOfPlanningParameters() {
        Factory f = factory();
        Reply created = planning(f, f.raw(), "BUY", 7, "100", "\"25\"");
        assertThat(created.status()).as(created.body().toString()).isEqualTo(201);
        assertThat(planning(f, f.raw(), "BUY", 7, "100", "null").code()).isEqualTo("MEP-MFG-ITEM-PLANNING-INVALID");
        assertThat(planning(f, f.service(), "BUY", 7, "0", "null").fields()).containsExactly("itemId");
        assertThat(planning(f, f.product(), "MAKE", 1001, "0", "null").fields()).containsExactly("leadTimeDays");
        assertThat(planning(f, f.product(), "MAKE", 3, "0", "\"0\"").fields()).containsExactly("lotMultiple");
        Reply edited = edit(
                f,
                "/api/item-plannings/" + created.id(),
                created.etag(),
                "{\"procurement\":\"MAKE\",\"leadTimeDays\":2,\"safetyStock\":\"5\",\"lotMultiple\":null}");
        assertThat(edited.text("procurement")).isEqualTo("MAKE");
        assertThat(edited.body().path("lotMultiple").isNull()).isTrue();
        assertThat(call(f, get("/api/item-plannings").param("itemId", f.raw().toString()), PLANNER)
                        .body()
                        .path("totalItems")
                        .asInt())
                .isEqualTo(1);
    }

    @Test
    void plannedCostIsAppendOnlyAndTheLastRowOfADayWins() {
        Factory f = factory();
        assertThat(plannedCost(f, f.raw(), "2026-01-01", "1000").fields()).containsExactly("itemId");
        assertThat(plannedCost(f, f.product(), "2026-01-01", "0").fields()).containsExactly("unitCost");
        assertThat(plannedCost(f, f.product(), "2026-01-01", "150000").status()).isEqualTo(201);
        assertThat(plannedCost(f, f.product(), "2026-01-01", "160000").status()).isEqualTo(201);
        plannedCost(f, f.product(), "2026-07-01", "170000");
        assertThat(plannedCostAt(f, "2026-06-30").text("unitCost"))
                .as("nhập lại cùng ngày thì dòng sau thay dòng trước")
                .isEqualTo("160000.0000");
        assertThat(plannedCostAt(f, "2026-07-01").text("unitCost")).isEqualTo("170000.0000");
        assertThat(plannedCostAt(f, "2025-12-31").status()).isEqualTo(404);
        assertThat(AsTenantUser.sqlState("mep_app", f.tenant(), "update mfg.planned_cost set unit_cost = 1"))
                .as("ứng dụng không có quyền sửa")
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState("mep_owner", f.tenant(), "delete from mfg.planned_cost"))
                .as("trigger chỉ thêm")
                .isEqualTo("MEP03");
        assertThat(call(f, get("/api/planned-costs"), PLANNER).status())
                .as("giá vốn là quyền riêng")
                .isEqualTo(403);
    }

    @Test
    void definitionsNeedTheirPermissionAndStayInsideTheTenant() {
        Factory f = factory();
        Factory other = factory();
        UUID center = workCenter(f, "CAT", f.workshop()).id();
        Reply draft = bom(f, f.product(), "2026-01-01", material(f.raw(), f.kg(), "4", "0"));
        routing(f, f.product(), "2026-01-01", operation("Cắt", center));
        planning(f, f.raw(), "BUY", 7, "0", "null");
        plannedCost(f, f.product(), "2026-01-01", "150000");

        assertThat(call(f, versionAction(draft, "activate"), "manufacturing.bom:read", "manufacturing.bom:create")
                        .status())
                .isEqualTo(403);
        assertThat(call(other, get("/api/boms/" + draft.id()), PLANNER).status())
                .isEqualTo(404);
        for (String table :
                List.of("work_center", "bom", "bom_line", "routing", "routing_op", "item_planning", "planned_cost")) {
            String count = "select count(*) from mfg." + table;
            assertThat(AsTenantUser.count("mep_app", f.tenant(), count))
                    .as(table)
                    .isEqualTo(1);
            assertThat(AsTenantUser.count("mep_app", other.tenant(), count))
                    .as(table + " ở tenant khác")
                    .isZero();
        }
    }

    @Test
    void importedRowsBecomeDraftVersions() {
        Factory f = factory();
        UUID center = workCenter(f, "CAT", f.workshop()).id();
        assertThat(center).isNotNull();
        load(f, "BOM", BOM_HEADER + """
                SP,2026-01-01,1,MATERIAL,NVL,BAO,2,2.5,
                BTP,2026-01-01,10,material,nvl,KG,4,,
                sp,2026-01-01,1,MATERIAL,BTP,CAI,1,,
                SP,2026-01-01,1,SCRAP,PL,KG,0.5,,3000
                """);
        JsonNode boms = call(f, get("/api/boms").param("itemId", f.product().toString()), PLANNER)
                .body()
                .path("items");
        assertThat(boms.size()).isEqualTo(1);
        assertThat(boms.path(0).path("status").asString("")).isEqualTo("DRAFT");
        Reply bom = call(f, get("/api/boms/" + boms.path(0).path("id").asString("")), PLANNER);
        assertThat(bom.body().path("lines").size()).as("ba dòng của SP").isEqualTo(3);
        assertThat(bom.body().path("lines").path(0).path("baseQuantity").asString(""))
                .isEqualTo("50.0000");

        load(f, "ROUTING", ROUTING_HEADER + """
                SP,2026-01-01,20,Hàn,CAT,,0.5,12000
                SP,2026-01-01,10,Cắt,cat,0.1,0.25,9000
                """);
        JsonNode routings = call(
                        f, get("/api/routings").param("itemId", f.product().toString()), PLANNER)
                .body()
                .path("items");
        Reply routing =
                call(f, get("/api/routings/" + routings.path(0).path("id").asString("")), PLANNER);
        assertThat(routing.body().path("operations").path(0).path("name").asString(""))
                .as("xếp theo op_no, không theo thứ tự dòng")
                .isEqualTo("Cắt");
        assertThat(routing.body().path("operations").path(1).path("pieceRate").asString(""))
                .isEqualTo("12000.0000");
    }

    @Test
    void importErrorsPointAtTheRowAndColumn() {
        Factory f = factory();
        workCenter(f, "CAT", f.workshop());
        assertThat(errors(f, "BOM", BOM_HEADER + """
                SP,2026-01-01,1,MATERIAL,NVL,KG,2,,
                SP,2026-02-01,2,MATERIAL,BTP,CAI,1,,
                SP,2026-01-01,1,PART,KHONG,CAI,0,,
                """))
                .contains("effective_from", "output_quantity", "kind", "item_code", "quantity");
        assertThat(errors(f, "BOM", BOM_HEADER + """
                SP,2026-01-01,1,MATERIAL,NVL,CAI,2,,
                SP,2026-01-01,1,MATERIAL,BTP,CAI,1,,5
                """))
                .as("quy tắc của cả BOM cũng chỉ đúng dòng và cột")
                .contains("uom_code", "estimated_unit_value");
        assertThat(errors(f, "ROUTING", ROUTING_HEADER + """
                SP,2026-01-01,10,Cắt,CAT,,,
                SP,2026-01-01,10,Hàn,CAT,,,
                NVL,2026-01-01,0,Hàn,HAN,-1,,
                """))
                .contains("op_no", "product_code", "work_center_code", "machine_hours");

        load(f, "BOM", BOM_HEADER + "SP,2026-01-01,1,MATERIAL,NVL,KG,2,,\n");
        assertThat(errors(f, "BOM", BOM_HEADER + "SP,2026-01-01,1,MATERIAL,NVL,KG,3,,\n"))
                .as("mặt hàng còn bản nháp")
                .contains("product_code");
    }

    // ---------------------------------------------------------------- dữ liệu và lời gọi

    private Factory factory() {
        UUID tenant = TenantFixtures.newTenant();
        UUID root = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        return AsTenantUser.callAsUser(
                tenant,
                UUID.randomUUID(),
                () -> {
                    UUID factory = orgUnits.create("NM", "Nhà máy", OrgUnitType.FACTORY, root, null, null, null)
                            .requireId();
                    UUID workshop = orgUnits.create("PX", "Phân xưởng", OrgUnitType.WORKSHOP, factory, null, null, null)
                            .requireId();
                    UUID kg = uoms.create("KG", "Kilogam", 4).requireId();
                    UUID bag = uoms.create("BAO", "Bao", 0).requireId();
                    UUID piece = uoms.create("CAI", "Cái", 0).requireId();
                    UUID raw = item("NVL", ItemType.RAW_MATERIAL, kg);
                    conversions.create(raw, bag, new BigDecimal("25"));
                    return new Factory(
                            tenant,
                            UUID.randomUUID(),
                            factory,
                            workshop,
                            kg,
                            bag,
                            piece,
                            raw,
                            item("PL", ItemType.RAW_MATERIAL, kg),
                            item("BTP", ItemType.SEMI_FINISHED, piece),
                            item("BTP2", ItemType.SEMI_FINISHED, piece),
                            item("SP", ItemType.FINISHED_GOOD, piece),
                            item("DV", ItemType.SERVICE, piece));
                },
                MASTER);
    }

    private UUID item(String code, ItemType type, UUID uom) {
        return items.create(code, "Mặt hàng " + code, type, null, uom, ItemTracking.NONE, false, null)
                .requireId();
    }

    private Reply workCenter(Factory f, String code, UUID orgUnit) {
        return call(
                f,
                postJson(
                        "/api/work-centers",
                        "{\"code\":\"" + code + "\",\"name\":\"Máy cắt\",\"orgUnitId\":\"" + orgUnit + "\"}"),
                PLANNER);
    }

    private static String operation(String name, UUID center) {
        return "{\"name\":\"" + name + "\",\"workCenterId\":\"" + center
                + "\",\"laborHours\":\"0.25\",\"pieceRate\":\"9000\"}";
    }

    private Reply routing(Factory f, UUID item, String day, String... operations) {
        return call(
                f,
                postJson(
                        "/api/routings",
                        "{\"itemId\":\"" + item + "\",\"effectiveFrom\":\"" + LocalDate.parse(day)
                                + "\",\"operations\":[" + String.join(",", operations) + "]}"),
                PLANNER);
    }

    private static String material(UUID item, UUID uom, String quantity, String scrapPercent) {
        return "{\"kind\":\"MATERIAL\",\"itemId\":\"" + item + "\",\"uomId\":\"" + uom + "\",\"quantity\":\"" + quantity
                + "\",\"scrapPercent\":\"" + scrapPercent + "\"}";
    }

    private static String scrap(UUID item, UUID uom, String quantity, String unitValue) {
        return "{\"kind\":\"SCRAP\",\"itemId\":\"" + item + "\",\"uomId\":\"" + uom + "\",\"quantity\":\"" + quantity
                + "\",\"estimatedUnitValue\":" + unitValue + "}";
    }

    private static String bomBody(String day, String... lines) {
        return "{\"effectiveFrom\":\"" + day + "\",\"outputQuantity\":\"1\",\"lines\":[" + String.join(",", lines)
                + "]}";
    }

    private Reply bom(Factory f, UUID item, String day, String... lines) {
        return call(
                f,
                postJson(
                        "/api/boms",
                        "{\"itemId\":\"" + item + "\"," + bomBody(day, lines).substring(1)),
                PLANNER);
    }

    private Reply activeBom(Factory f, UUID item, String... lines) {
        Reply active = act(f, "boms", bom(f, item, "2026-01-01", lines), "activate");
        assertThat(active.status()).as(active.body().toString()).isEqualTo(200);
        return active;
    }

    private Reply act(Factory f, String path, Reply version, String action) {
        return call(
                f,
                postJson("/api/" + path + "/" + version.id() + "/" + action, "{}")
                        .header("If-Match", Objects.requireNonNull(version.etag())),
                PLANNER);
    }

    private static MockHttpServletRequestBuilder versionAction(Reply bom, String action) {
        return postJson("/api/boms/" + bom.id() + "/" + action, "{}")
                .header("If-Match", Objects.requireNonNull(bom.etag()));
    }

    private Reply effective(Factory f, UUID item, String day) {
        return call(
                f, get("/api/boms/effective").param("itemId", item.toString()).param("date", day), PLANNER);
    }

    private Reply retire(Factory f, UUID item) {
        Reply current = call(f, get("/api/items/" + item), MASTER);
        return call(
                f,
                put("/api/items/" + item)
                        .header("If-Match", Objects.requireNonNull(current.etag()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Mặt hàng\",\"accountingGroup\":\"" + current.text("accountingGroup")
                                + "\",\"status\":\"INACTIVE\"}"),
                MASTER);
    }

    private Reply planning(Factory f, UUID item, String procurement, int days, String safety, String lot) {
        return call(
                f,
                postJson(
                        "/api/item-plannings",
                        "{\"itemId\":\"" + item + "\",\"procurement\":\"" + procurement + "\",\"leadTimeDays\":" + days
                                + ",\"safetyStock\":\"" + safety + "\",\"lotMultiple\":" + lot + "}"),
                PLANNER);
    }

    private Reply plannedCost(Factory f, UUID item, String day, String cost) {
        return call(
                f,
                postJson(
                        "/api/planned-costs",
                        "{\"itemId\":\"" + item + "\",\"effectiveFrom\":\"" + day + "\",\"unitCost\":\"" + cost
                                + "\"}"),
                COSTING);
    }

    private Reply plannedCostAt(Factory f, String day) {
        return call(
                f,
                get("/api/planned-costs/effective")
                        .param("itemId", f.product().toString())
                        .param("date", day),
                COSTING);
    }

    private Reply edit(Factory f, String uri, @Nullable String etag, String body) {
        return call(
                f,
                put(uri).header("If-Match", Objects.requireNonNull(etag))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body),
                PLANNER);
    }

    private Reply remove(Factory f, String uri, @Nullable String etag) {
        MockHttpServletRequestBuilder request = delete(uri);
        return call(f, etag == null ? request : request.header("If-Match", etag), PLANNER);
    }

    private Reply upload(Factory f, String kind, String csv) {
        return call(
                f,
                post("/api/import-batches")
                        .param("kind", kind)
                        .param("fileName", "dinh-muc.csv")
                        .contentType(MediaType.parseMediaType("text/csv"))
                        .content(csv.getBytes(StandardCharsets.UTF_8)),
                PLANNER);
    }

    private void load(Factory f, String kind, String csv) {
        Reply staged = upload(f, kind, csv);
        assertThat(staged.body().path("errorRows").asInt(-1))
                .as(staged.body().toString())
                .isZero();
        Reply committed = call(
                f,
                postJson("/api/import-batches/" + staged.id() + "/commit", "{}")
                        .header("If-Match", Objects.requireNonNull(staged.etag())),
                PLANNER);
        assertThat(committed.text("status")).as(committed.body().toString()).isEqualTo("COMMITTED");
    }

    /** Thân tệp lỗi của lô: mỗi dòng lỗi có số dòng, cột và lý do. */
    private String errors(Factory f, String kind, String csv) {
        Reply staged = upload(f, kind, csv);
        assertThat(staged.body().path("errorRows").asInt()).isPositive();
        try {
            return mvc.perform(get("/api/import-batches/" + staged.id() + "/errors")
                            .with(authentication(TestPrincipals.user(f.tenant(), f.user(), PLANNER))))
                    .andReturn()
                    .getResponse()
                    .getContentAsString(StandardCharsets.UTF_8)
                    .lines()
                    .skip(1)
                    .reduce("", (all, line) -> all + line + "\n");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Reply call(Factory f, MockHttpServletRequestBuilder request, String... permissions) {
        try {
            MockHttpServletResponse response = mvc.perform(
                            request.with(authentication(TestPrincipals.user(f.tenant(), f.user(), permissions))))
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
