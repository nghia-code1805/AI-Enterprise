package vn.mep.masterdata.internal.item;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.util.Collections;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.ObjectMapper;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/** Mặt hàng và quy đổi đơn vị tính qua HTTP (ADR 0028, lát 3): mã lỗi, {@code If-Match}, hệ số dạng chuỗi, trường cố định. */
@MepIntegrationTest
@AutoConfigureMockMvc
class ItemApiIT {

    private static final String[] ALL = {
        "masterdata.uom:read", "masterdata.uom:create", "masterdata.uom:update",
        "masterdata.item:read", "masterdata.item:create", "masterdata.item:update",
        "masterdata.uom-conversion:read", "masterdata.uom-conversion:create", "masterdata.uom-conversion:update"
    };

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Test
    void anItemIsCreatedWithItsDefaultGroupAndEditedWithIfMatch() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        String uom = idOf(mvc.perform(postJson("/api/uoms", "{\"code\":\"kg\",\"name\":\"Ki-lô-gam\",\"decimals\":3}")
                        .with(user(tenant)))
                .andExpect(status().isCreated())
                .andReturn());

        String id = idOf(mvc.perform(postJson(
                                "/api/items",
                                "{\"code\":\"THEP01\",\"name\":\" Thép tấm \",\"itemType\":\"RAW_MATERIAL\","
                                        + "\"baseUomId\":\"" + uom + "\"}")
                        .with(user(tenant)))
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.name").value("Thép tấm"))
                .andExpect(jsonPath("$.accountingGroup").value("RAW_MATERIAL"))
                .andExpect(jsonPath("$.tracking").value("NONE"))
                .andExpect(jsonPath("$.hasExpiry").value(false))
                .andExpect(jsonPath("$.vatCategory").value("STANDARD"))
                .andReturn());

        String update = "{\"name\":\"Thép tấm 2mm\",\"accountingGroup\":\"MERCHANDISE\",\"status\":\"ACTIVE\","
                + "\"vatCategory\":\"REDUCED\"}";
        mvc.perform(put("/api/items/" + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(update)
                        .with(user(tenant)))
                .andExpect(status().isPreconditionRequired());
        mvc.perform(put("/api/items/" + id)
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(update)
                        .with(user(tenant)))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.accountingGroup").value("MERCHANDISE"))
                .andExpect(jsonPath("$.vatCategory").value("REDUCED"));
        mvc.perform(put("/api/items/" + id)
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(update)
                        .with(user(tenant)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-API-CONFLICT"));
        // loại, đơn vị cơ sở, cách theo dõi không sửa được: field lạ trong thân PUT là 400
        mvc.perform(put("/api/items/" + id)
                        .header("If-Match", "\"1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                "{\"name\":\"X\",\"accountingGroup\":\"TOOLS\",\"status\":\"ACTIVE\",\"tracking\":\"LOT\"}")
                        .with(user(tenant)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-MALFORMED-BODY"));
        // bỏ trống loại thuế khi sửa là giữ nguyên (GĐ 2, D-19)
        mvc.perform(put("/api/items/" + id)
                        .header("If-Match", "\"1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                "{\"name\":\"Thép tấm 3mm\",\"accountingGroup\":\"MERCHANDISE\",\"status\":\"ACTIVE\"}")
                        .with(user(tenant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vatCategory").value("REDUCED"));

        mvc.perform(get("/api/items?status=INACTIVE").with(user(tenant)))
                .andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(get("/api/items?status=ACTIVE").with(user(tenant)))
                .andExpect(jsonPath("$.items.length()").value(1));
    }

    @Test
    void pastedCodesAreLookedUpInOneRequest() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        String cai = idOf(mvc.perform(postJson("/api/uoms", "{\"code\":\"cai\",\"name\":\"Cái\",\"decimals\":0}")
                        .with(user(tenant)))
                .andReturn());
        String thung = idOf(mvc.perform(postJson("/api/uoms", "{\"code\":\"thung\",\"name\":\"Thùng\",\"decimals\":0}")
                        .with(user(tenant)))
                .andReturn());
        String bia = idOf(mvc.perform(postJson(
                                "/api/items",
                                "{\"code\":\"BIA-01\",\"name\":\"Bia\",\"itemType\":\"MERCHANDISE\",\"baseUomId\":\""
                                        + cai + "\"}")
                        .with(user(tenant)))
                .andReturn());
        mvc.perform(postJson(
                                "/api/items",
                                "{\"code\":\"AO\",\"name\":\"Áo\",\"itemType\":\"MERCHANDISE\",\"baseUomId\":\"" + cai
                                        + "\"}")
                        .with(user(tenant)))
                .andExpect(status().isCreated());
        mvc.perform(postJson(
                                "/api/items/" + bia + "/uom-conversions",
                                "{\"uomId\":\"" + thung + "\",\"factor\":\"24\"}")
                        .with(user(tenant)))
                .andExpect(status().isCreated());

        var reader = user(tenant, "masterdata.item:read");
        mvc.perform(get("/api/items/by-codes?codes=bia-01,AO,KHONG-CO,Bia-01").with(reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].item.code").value("AO"))
                .andExpect(jsonPath("$[1].item.id").value(bia))
                .andExpect(jsonPath("$[1].uoms.length()").value(2))
                .andExpect(jsonPath("$[1].uoms[0].id").value(cai))
                .andExpect(jsonPath("$[1].uoms[1].name").value("Thùng"));
        mvc.perform(get("/api/items/by-codes?codes=" + String.join(",", Collections.nCopies(51, "AO")))
                        .with(reader))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/items/by-codes?codes=").with(reader)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/items/by-codes").with(reader)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/items/by-codes?codes=AO").with(user(tenant, "masterdata.uom:read")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/items/by-codes?codes=AO").with(user(TenantFixtures.newTenant())))
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void badInputGetsItsOwnCodes() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        String uom = idOf(mvc.perform(postJson("/api/uoms", "{\"code\":\"cai\",\"name\":\"Cái\",\"decimals\":0}")
                        .with(user(tenant)))
                .andReturn());
        String base = "\"baseUomId\":\"" + uom + "\"";

        mvc.perform(postJson(
                                "/api/items",
                                "{\"code\":\"DV1\",\"name\":\"Dịch vụ\",\"itemType\":\"SERVICE\",\"tracking\":\"LOT\","
                                        + base + "}")
                        .with(user(tenant)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-MD-ITEM-INVALID"));
        mvc.perform(postJson("/api/items", "{\"code\":\"_x\",\"name\":\"A\",\"itemType\":\"TOOL\"," + base + "}")
                        .with(user(tenant)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[?(@.field=='code')]").exists());
        mvc.perform(postJson("/api/items", "{\"code\":\"OK\",\"name\":\"A\",\"itemType\":\"LA\"," + base + "}")
                        .with(user(tenant)))
                .andExpect(status().isBadRequest());
        mvc.perform(postJson(
                                "/api/items",
                                "{\"code\":\"OK\",\"name\":\"A\",\"itemType\":\"TOOL\",\"shelfLifeDays\":0," + base
                                        + "}")
                        .with(user(tenant)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[?(@.field=='shelfLifeDays')]").exists());
        mvc.perform(postJson("/api/items", "{\"code\":\"OK\",\"name\":\"A\",\"itemType\":\"TOOL\"}")
                        .with(user(tenant)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[?(@.field=='baseUomId')]").exists());
    }

    @Test
    void conversionsUseAStringFactorAndOnlyChangeStatus() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        String cai = idOf(mvc.perform(postJson("/api/uoms", "{\"code\":\"cai\",\"name\":\"Cái\",\"decimals\":0}")
                        .with(user(tenant)))
                .andReturn());
        String thung = idOf(mvc.perform(postJson("/api/uoms", "{\"code\":\"thung\",\"name\":\"Thùng\",\"decimals\":0}")
                        .with(user(tenant)))
                .andReturn());
        String item = idOf(mvc.perform(postJson(
                                "/api/items",
                                "{\"code\":\"BIA\",\"name\":\"Bia\",\"itemType\":\"MERCHANDISE\",\"baseUomId\":\"" + cai
                                        + "\"}")
                        .with(user(tenant)))
                .andReturn());
        String path = "/api/items/" + item + "/uom-conversions";

        String id = idOf(mvc.perform(postJson(path, "{\"uomId\":\"" + thung + "\",\"factor\":\"24\"}")
                        .with(user(tenant)))
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.factor").value("24.000000"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andReturn());
        mvc.perform(postJson(path, "{\"uomId\":\"" + thung + "\",\"factor\":\"12\"}")
                        .with(user(tenant)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-MD-CODE-TAKEN"));
        mvc.perform(postJson(path, "{\"uomId\":\"" + cai + "\",\"factor\":\"2\"}")
                        .with(user(tenant)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-MD-CONVERSION-INVALID"));
        for (String bad : new String[] {"\"0\"", "\"-3\"", "\"1.1234567\"", "\"12345678901234\""}) {
            mvc.perform(postJson(path, "{\"uomId\":\"" + thung + "\",\"factor\":" + bad + "}")
                            .with(user(tenant)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors[?(@.field=='factor')]").exists());
        }

        // hệ số không sửa được: PUT chỉ nhận trạng thái
        mvc.perform(put(path + "/" + id)
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"INACTIVE\",\"factor\":\"30\"}")
                        .with(user(tenant)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-MALFORMED-BODY"));
        mvc.perform(put(path + "/" + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"INACTIVE\"}")
                        .with(user(tenant)))
                .andExpect(status().isPreconditionRequired());
        mvc.perform(put(path + "/" + id)
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"INACTIVE\"}")
                        .with(user(tenant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INACTIVE"));
        mvc.perform(get(path).with(user(tenant)))
                .andExpect(jsonPath("$.items.length()").value(1));
        mvc.perform(get("/api/items/" + UUID.randomUUID() + "/uom-conversions").with(user(tenant)))
                .andExpect(status().isNotFound());
    }

    @Test
    void permissionsAreEnforcedAndOtherTenantsSeeNothing() throws Exception {
        UUID a = TenantFixtures.newTenant();
        UUID b = TenantFixtures.newTenant();
        String uom = idOf(mvc.perform(postJson("/api/uoms", "{\"code\":\"kg\",\"name\":\"Kg\",\"decimals\":3}")
                        .with(user(a)))
                .andReturn());
        String id = idOf(mvc.perform(postJson(
                                "/api/items",
                                "{\"code\":\"RIENG\",\"name\":\"A\",\"itemType\":\"MERCHANDISE\",\"baseUomId\":\"" + uom
                                        + "\"}")
                        .with(user(a)))
                .andReturn());

        mvc.perform(get("/api/items").with(user(a, "masterdata.uom:read")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-API-FORBIDDEN"));
        mvc.perform(get("/api/items/" + id + "/uom-conversions").with(user(a, "masterdata.item:read")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/items/" + id).with(user(b))).andExpect(status().isNotFound());
        mvc.perform(get("/api/items").with(user(b)))
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    private String idOf(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString())
                .get("id")
                .asString();
    }

    private static RequestPostProcessor user(UUID tenant, String... permissions) {
        return authentication(
                TestPrincipals.user(tenant, UUID.randomUUID(), permissions.length == 0 ? ALL : permissions));
    }
}
