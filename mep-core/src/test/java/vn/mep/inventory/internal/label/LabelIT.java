package vn.mep.inventory.internal.label;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.inventory.MoveType;
import vn.mep.inventory.internal.label.ScanService.ScanMatch;
import vn.mep.inventory.internal.label.ScanService.ScannedKind;
import vn.mep.inventory.internal.movement.StockMoveService;
import vn.mep.masterdata.ItemTracking;
import vn.mep.masterdata.WarehouseType;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.masterdata.internal.item.ItemBarcode;
import vn.mep.masterdata.internal.item.ItemBarcodeService;
import vn.mep.masterdata.internal.item.ItemService;
import vn.mep.masterdata.internal.item.ItemType;
import vn.mep.masterdata.internal.item.UomConversionService;
import vn.mep.masterdata.internal.uom.UomService;
import vn.mep.masterdata.internal.warehouse.LocationService;
import vn.mep.masterdata.internal.warehouse.LocationType;
import vn.mep.masterdata.internal.warehouse.WarehouseService;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportTarget;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;
import vn.mep.testsupport.web.ApiRequests;

/** Mã vạch, tem và tra mã (GĐ 5 lát 5b) trên PostgreSQL thật. */
@MepWorkerIntegrationTest
class LabelIT {

    private static final LocalDate DAY = LocalDate.of(2027, 1, 10);
    private static final String LOT = "Lô 7|đợt 2";

    private static final String[] KEEPER = {
        "inventory.stock-balance:read", "inventory.stock-move:read", "inventory.stock-move:create"
    };
    private static final String[] MASTER = {
        "masterdata.uom:create",
        "masterdata.item:read",
        "masterdata.item:create",
        "masterdata.item:update",
        "masterdata.uom-conversion:create",
        "masterdata.warehouse:create",
        "masterdata.location:create"
    };

    @Autowired
    ScanService scans;

    @Autowired
    ItemBarcodeService barcodes;

    @Autowired
    ItemService items;

    @Autowired
    UomService uoms;

    @Autowired
    UomConversionService conversions;

    @Autowired
    WarehouseService warehouses;

    @Autowired
    LocationService locations;

    @Autowired
    StockMoveService moves;

    @Autowired
    List<ImportTarget> importTargets;

    @Autowired
    MockMvc mvc;

    @Autowired
    TransactionTemplate tx;

    private record Company(
            UUID tenant,
            UUID box,
            UUID carton,
            UUID milk,
            UUID yogurt,
            UUID warehouse,
            UUID zone,
            UUID bin,
            UUID otherZone,
            UUID receipt) {}

    @Test
    void aScannedCodeFindsEveryPlaceItCouldMean() {
        Company c = company();
        as(c, () -> barcodes.create(c.milk(), c.box(), "8934567890123"), MASTER);
        as(c, () -> barcodes.create(c.milk(), c.carton(), "18934567890120"), MASTER);

        assertThat(scan(c, "8934567890123")).singleElement().satisfies(match -> {
            assertThat(match.kind()).isEqualTo(ScannedKind.ITEM);
            assertThat(match.uomId()).isEqualTo(c.box());
            assertThat(match.itemCode()).isEqualTo("SUA");
        });
        assertThat(scan(c, " 18934567890120 "))
                .as("mã trên thùng ra đơn vị thùng")
                .singleElement()
                .satisfies(match -> assertThat(match.uomId()).isEqualTo(c.carton()));
        assertThat(scan(c, "sua"))
                .singleElement()
                .satisfies(match -> assertThat(match.itemId()).isEqualTo(c.milk()));
        assertThat(scan(c, "l-chung"))
                .as("hai mặt hàng trùng số lô thì trả cả hai")
                .extracting(ScanMatch::kind, ScanMatch::itemCode)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple(ScannedKind.LOT, "SUA"),
                        org.assertj.core.groups.Tuple.tuple(ScannedKind.LOT, "CHUA"));
        assertThat(scan(c, "không-có-mã-này")).isEmpty();

        assertThat(scan(c, "I|SUA")).extracting(ScanMatch::itemId).containsExactly(c.milk());
        assertThat(scan(c, "L|SUA|" + LOT)).singleElement().satisfies(match -> {
            assertThat(match.lotNo()).isEqualTo(LOT);
            assertThat(match.expiryDate()).isEqualTo(LocalDate.of(2027, 3, 15));
        });
        assertThat(scan(c, "L|CHUA|" + LOT)).as("tem chỉ khớp đúng mặt hàng").isEmpty();
        assertThat(scan(c, "V|K1|A-01")).singleElement().satisfies(match -> {
            assertThat(match.kind()).isEqualTo(ScannedKind.LOCATION);
            assertThat(match.locationId()).isEqualTo(c.bin());
        });
        assertThat(scan(c, "V|K9|A-01")).isEmpty();
    }

    @Test
    void anotherCompanySeesNothingOfOurLabels() {
        Company ours = company();
        as(ours, () -> barcodes.create(ours.milk(), ours.box(), "8934567890123"), MASTER);
        UUID other = TenantFixtures.newTenant();

        for (String code : List.of("8934567890123", "I|SUA", "L|SUA|" + LOT, "V|K1|A-01", "L-CHUNG")) {
            assertThat(AsTenantUser.callAsUser(other, UUID.randomUUID(), () -> scans.find(code), KEEPER))
                    .as(code)
                    .isEmpty();
        }
    }

    @Test
    void printedLabelsLeadBackToWhatTheyName() throws Exception {
        Company c = company();
        var keeper = authentication(TestPrincipals.newUser(c.tenant(), KEEPER));

        List<String> codes = QrReader.read(labels(c, "stockMoveId=" + c.receipt() + "&size=ROLL_50X30&copies=2"), 1, 1);
        assertThat(codes)
                .containsExactly(
                        "L|SUA|" + LOT,
                        "L|SUA|" + LOT,
                        "L|SUA|L-CHUNG",
                        "L|SUA|L-CHUNG",
                        "L|CHUA|L-CHUNG",
                        "L|CHUA|L-CHUNG");
        for (String code : codes) {
            assertThat(scan(c, code)).hasSize(1);
        }
        assertThat(QrReader.read(labels(c, "itemIds=" + c.milk() + "," + c.yogurt() + "&size=A4_24"), 3, 8))
                .containsExactly("I|SUA", "I|CHUA");
        assertThat(QrReader.read(labels(c, "warehouseId=" + c.warehouse() + "&size=A4_24"), 3, 8))
                .containsExactly("V|K1|A", "V|K1|A-01", "V|K1|B");
        assertThat(QrReader.read(
                        labels(c, "warehouseId=" + c.warehouse() + "&underLocationId=" + c.zone() + "&size=A4_24"),
                        3,
                        8))
                .as("chỉ khu A và ô bên dưới")
                .containsExactly("V|K1|A", "V|K1|A-01");
        assertThat(QrReader.read(labels(c, "locationIds=" + c.bin() + "&size=ROLL_50X30"), 1, 1))
                .containsExactly("V|K1|A-01");

        for (String bad : List.of(
                "size=A4_24",
                "itemIds=" + c.milk() + "&warehouseId=" + c.warehouse() + "&size=A4_24",
                "itemIds=" + c.milk() + "&underLocationId=" + c.zone() + "&size=A4_24",
                "itemIds=" + c.milk() + "&size=A4_24&copies=101",
                "itemIds=" + c.milk() + "&size=A5")) {
            mvc.perform(get("/api/stock-labels?" + bad).with(keeper)).andExpect(status().isBadRequest());
        }
        StringBuilder many = new StringBuilder("itemIds=" + c.milk());
        many.append(",").append(c.yogurt());
        for (int i = 0; i < 4; i++) {
            String code = "THEM-" + i;
            many.append(",").append(item(c, code));
        }
        mvc.perform(get("/api/stock-labels?" + many + "&size=A4_24&copies=100").with(keeper))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("copies"));
        mvc.perform(get("/api/stock-labels?size=A4_24&itemIds=" + UUID.randomUUID())
                        .with(keeper))
                .andExpect(status().isNotFound());
        var stranger = authentication(TestPrincipals.newUser(c.tenant()));
        mvc.perform(get("/api/scan?code=SUA").with(stranger)).andExpect(status().isForbidden());
        mvc.perform(get("/api/stock-labels?size=A4_24&itemIds=" + c.milk()).with(stranger))
                .andExpect(status().isForbidden());
    }

    @Test
    void aBarcodeInUseBelongsToOneItem() throws Exception {
        Company c = company();
        var master = authentication(TestPrincipals.newUser(c.tenant(), MASTER));
        String uri = "/api/items/" + c.milk() + "/barcodes";
        mvc.perform(ApiRequests.postJson(uri, "{\"uomId\":\"" + c.carton() + "\",\"code\":\"SUA 24/01\"}")
                        .with(master))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("SUA 24/01"));
        for (String code : List.of("I|SUA", " 123", "sữa", "")) {
            mvc.perform(ApiRequests.postJson(uri, "{\"uomId\":\"" + c.box() + "\",\"code\":\"" + code + "\"}")
                            .with(master))
                    .andExpect(status().isBadRequest());
        }
        assertThatThrownBy(() -> as(c, () -> barcodes.create(c.yogurt(), c.box(), "SUA 24/01"), MASTER))
                .satisfies(e -> assertCode(e, MasterDataErrorCode.BARCODE_TAKEN))
                .hasMessageContaining("SUA");
        assertThatThrownBy(() -> as(c, () -> barcodes.create(c.yogurt(), c.carton(), "CHUA-T"), MASTER))
                .as("sữa chua không có quy đổi thùng")
                .satisfies(e -> assertCode(e, MasterDataErrorCode.CONVERSION_INVALID));

        // Ngừng dùng thì mã sang được mặt hàng khác, và không bật lại được ở chỗ cũ.
        ItemBarcode old = as(
                c,
                () -> barcodes.page(c.milk(), org.springframework.data.domain.Pageable.ofSize(10))
                        .getContent()
                        .get(0),
                MASTER);
        mvc.perform(put(uri + "/" + old.requireId())
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"INACTIVE\"}")
                        .with(master))
                .andExpect(status().isOk());
        assertThat(scan(c, "SUA 24/01")).isEmpty();
        as(c, () -> barcodes.create(c.yogurt(), c.box(), "SUA 24/01"), MASTER);
        assertThat(scan(c, "SUA 24/01")).extracting(ScanMatch::itemId).containsExactly(c.yogurt());
        assertThatThrownBy(
                        () -> as(c, () -> barcodes.update(c.milk(), old.requireId(), 1, MasterStatus.ACTIVE), MASTER))
                .satisfies(e -> assertCode(e, MasterDataErrorCode.BARCODE_TAKEN));
        assertThat(AsTenantUser.sqlState("mep_app", c.tenant(), "delete from md.item_barcode"))
                .isEqualTo("42501");
    }

    @Test
    void barcodesAreImportedByItemAndUomCode() {
        Company c = company();
        as(c, () -> barcodes.create(c.yogurt(), c.box(), "111"), MASTER);
        ImportTarget target = importTargets.stream()
                .filter(each -> each.kind().equals("ITEM_BARCODE"))
                .findFirst()
                .orElseThrow();
        List<ImportRecord> good = List.of(row(2, "SUA", null, "0123"), row(3, "sua", "THUNG", "0124"));
        assertThat(validate(c, target, good)).isEmpty();
        as(
                c,
                () -> {
                    tx.executeWithoutResult(status -> target.commit(good));
                    return true;
                },
                MASTER);
        assertThat(scan(c, "0124")).extracting(ScanMatch::uomId).containsExactly(c.carton());

        assertThat(validate(
                        c,
                        target,
                        List.of(
                                row(2, "SUA", null, "0123"),
                                row(3, "CHUA", "THUNG", "0200"),
                                row(4, "KHONG", null, "0201"),
                                row(5, "SUA", null, "0300"),
                                row(6, "CHUA", null, "0300"),
                                row(7, "SUA", null, "V|1"))))
                .extracting(ImportIssue::rowNo, ImportIssue::column)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(2, "barcode"),
                        org.assertj.core.groups.Tuple.tuple(3, "uom_code"),
                        org.assertj.core.groups.Tuple.tuple(4, "item_code"),
                        org.assertj.core.groups.Tuple.tuple(6, "barcode"),
                        org.assertj.core.groups.Tuple.tuple(7, "barcode"));
    }

    // ---- hỗ trợ ----

    private Company company() {
        UUID tenant = TenantFixtures.newTenant();
        UUID org = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        List<String> all = new ArrayList<>(List.of(MASTER));
        all.addAll(List.of(KEEPER));
        return AsTenantUser.callAsUser(
                tenant,
                UUID.randomUUID(),
                () -> {
                    UUID box = uoms.create("HOP", "Hộp", 0).requireId();
                    UUID carton = uoms.create("THUNG", "Thùng", 2).requireId();
                    UUID milk = items.create(
                                    "SUA", "Sữa tươi", ItemType.MERCHANDISE, null, box, ItemTracking.LOT, true, null)
                            .requireId();
                    conversions.create(milk, carton, new BigDecimal("24"));
                    UUID yogurt = items.create(
                                    "CHUA", "Sữa chua", ItemType.MERCHANDISE, null, box, ItemTracking.LOT, true, null)
                            .requireId();
                    UUID warehouse = warehouses
                            .create("K1", "Kho 1", WarehouseType.STANDARD, org, null)
                            .requireId();
                    UUID zone = locations
                            .create(warehouse, "A", "Khu A", LocationType.ZONE, null, null)
                            .requireId();
                    UUID bin = locations
                            .create(warehouse, "A-01", "Ô A-01", LocationType.BIN, zone, null)
                            .requireId();
                    UUID otherZone = locations
                            .create(warehouse, "B", "Khu B", LocationType.ZONE, null, null)
                            .requireId();
                    // Lô có ngay khi lưu dòng phiếu nhập, chưa cần duyệt.
                    UUID receipt = moves.create(new StockMoveService.ManualInput(
                                    MoveType.OPENING,
                                    DAY,
                                    warehouse,
                                    null,
                                    null,
                                    List.of(
                                            line(milk, box, bin, LOT),
                                            line(milk, box, bin, "L-CHUNG"),
                                            line(yogurt, box, bin, "L-CHUNG"))))
                            .requireId();
                    return new Company(tenant, box, carton, milk, yogurt, warehouse, zone, bin, otherZone, receipt);
                },
                all.toArray(String[]::new));
    }

    private static StockMoveService.LineInput line(UUID item, UUID uom, UUID bin, String lotNo) {
        return new StockMoveService.LineInput(
                null,
                item,
                uom,
                BigDecimal.TEN,
                new BigDecimal("1000"),
                bin,
                null,
                lotNo,
                LocalDate.of(2027, 3, 15),
                null);
    }

    private UUID item(Company c, String code) {
        return as(
                        c,
                        () -> items.create(
                                code, code, ItemType.MERCHANDISE, null, c.box(), ItemTracking.NONE, false, null),
                        MASTER)
                .requireId();
    }

    private byte[] labels(Company c, String query) throws Exception {
        return mvc.perform(get("/api/stock-labels?" + query)
                        .with(authentication(TestPrincipals.newUser(c.tenant(), KEEPER))))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
    }

    private List<ScanMatch> scan(Company c, String code) {
        return as(c, () -> scans.find(code), KEEPER);
    }

    private List<ImportIssue> validate(Company c, ImportTarget target, List<ImportRecord> rows) {
        return as(c, () -> java.util.Objects.requireNonNull(tx.execute(status -> target.validate(rows))), MASTER);
    }

    private static ImportRecord row(int rowNo, String item, @Nullable String uom, String barcode) {
        return new ImportRecord(
                rowNo,
                uom == null
                        ? Map.of("item_code", item, "barcode", barcode)
                        : Map.of("item_code", item, "uom_code", uom, "barcode", barcode));
    }

    private static void assertCode(Throwable thrown, ErrorCode code) {
        assertThat(thrown)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    private static <T> T as(Company c, Supplier<T> action, String... permissions) {
        return AsTenantUser.callAsUser(c.tenant(), UUID.randomUUID(), action, permissions);
    }
}
