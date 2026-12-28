package vn.mep.platform.internal.importing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import vn.mep.platform.internal.iam.DefaultRoleTemplates;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Nhập danh mục hàng loạt qua HTTP (ADR 0030): nạp CSV và .xlsx thô (không {@code Idempotency-Key}), lỗi theo dòng và tệp lỗi,
 * ghi chính thức qua service của module (khách hàng vào {@code DRAFT}), hủy rồi nạp lại, chống nạp trùng, quyền hai lớp và cách ly
 * tenant. Giới hạn hạ thấp bằng thuộc tính để thử trần cỡ tệp, số dòng và số lô mở.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
@TestPropertySource(
        properties = {"mep.imports.max-bytes=4096", "mep.imports.max-rows=5", "mep.imports.max-open-batches=4"})
class ImportApiIT {

    private static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);
    private static final MediaType XLSX =
            MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private static final String[] IMPORT = {
        "platform.import-batch:read",
        "platform.import-batch:create",
        "platform.import-batch:post",
        "platform.import-batch:cancel"
    };

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    ImportRowStore rows;

    @Autowired
    org.springframework.transaction.PlatformTransactionManager transactionManager;

    @Test
    void customersAreStagedReportedPerRowCancelledReuploadedAndCommittedAsDrafts() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        String bad = "code,name,tax_code\nKH1,Khách Một,0101234567\nKH2,Khách Hai,12\nKH1,Trùng mã,\n";

        JsonView first = upload(tenant, "CUSTOMER", bad)
                .andExpect(status().isCreated())
                .andReturn()
                .view();
        assertThat(first.string("status")).isEqualTo("STAGED");
        assertThat(first.string("totalRows")).isEqualTo("3");
        assertThat(first.string("errorRows")).isEqualTo("2");

        MvcResult errors = mvc.perform(
                        get("/api/import-batches/" + first.id() + "/errors").with(user(tenant)))
                .andExpect(status().isOk())
                .andReturn();
        String errorText = errors.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(errorText).contains("3,tax_code,").contains("4,code,trùng mã với dòng 2");

        mvc.perform(commit(tenant, first))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-PLT-IMPORT-HAS-ERRORS"));
        mvc.perform(get("/api/customers?status=DRAFT").with(user(tenant, "masterdata.customer:read")))
                .andExpect(jsonPath("$.items.length()").value(0));

        upload(tenant, "CUSTOMER", bad)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-PLT-IMPORT-DUPLICATE-FILE"))
                .andExpect(jsonPath("$.errors[0].field").value("existingBatchId"))
                .andExpect(jsonPath("$.errors[0].message").value(first.id()));
        mvc.perform(post("/api/import-batches/" + first.id() + "/cancel")
                        .header("If-Match", first.etag())
                        .header("Idempotency-Key", "cancel-" + first.id())
                        .with(user(tenant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        mvc.perform(get("/api/import-batches/" + first.id() + "/errors").with(user(tenant)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-PLT-IMPORT-NOT-STAGED"));

        String good = "code,name,tax_code,payment_term_days\nKH1,Khách Một,0101234567,30\nKH2,Khách Hai,,\n";
        JsonView second = upload(tenant, "CUSTOMER", good)
                .andExpect(status().isCreated())
                .andReturn()
                .view();
        assertThat(second.string("errorRows")).isEqualTo("0");
        JsonView committed = new JsonViewHolder(
                        mvc.perform(commit(tenant, second))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.status").value("COMMITTED"))
                                .andExpect(jsonPath("$.committedAt").exists())
                                .andReturn(),
                        json)
                .view();

        mvc.perform(get("/api/customers?status=DRAFT").with(user(tenant, "masterdata.customer:read")))
                .andExpect(jsonPath("$.items.length()").value(2));
        // Cách ly tenant: lô và khách hàng không thấy từ tenant khác.
        UUID other = TenantFixtures.newTenant();
        mvc.perform(get("/api/import-batches/" + second.id()).with(user(other))).andExpect(status().isNotFound());
        mvc.perform(get("/api/import-batches").with(user(other)))
                .andExpect(jsonPath("$.items.length()").value(0));

        upload(tenant, "CUSTOMER", good)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-PLT-IMPORT-DUPLICATE-FILE"));
        // Khóa mới: cùng khóa thì bản phản hồi 2xx đã lưu được phát lại (Idempotent-Replayed), không chạy lại.
        mvc.perform(post("/api/import-batches/" + committed.id() + "/commit")
                        .header("If-Match", committed.etag())
                        .header("Idempotency-Key", "again-" + committed.id())
                        .with(user(tenant)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-PLT-IMPORT-NOT-STAGED"));
    }

    @Test
    void itemsAndWarehousesCanComeFromAnXlsxAndResolveCodesAgainstExistingRecords() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID orgUnit = TenantFixtures.ensureOrgUnit(tenant, UUID.randomUUID());
        String orgCode = "DV-" + orgUnit.toString().replace("-", "").substring(0, 20);
        mvc.perform(postJson("/api/uoms", "{\"code\":\"kg\",\"name\":\"Ki-lô-gam\",\"decimals\":3}")
                        .with(user(tenant, "masterdata.uom:create")))
                .andExpect(status().isCreated());

        byte[] items = xlsx(
                new String[] {"code", "name", "item_type", "base_uom_code", "has_expiry"},
                new String[] {"VT1", "Ván gỗ", "RAW_MATERIAL", "KG", "no"},
                new String[] {"VT2", "Sữa", "MERCHANDISE", "kg", "yes"},
                new String[] {"VT3", "Đinh", "RAW_MATERIAL", "cai", "no"});
        JsonView staged = uploadBytes(tenant, "ITEM", items, XLSX)
                .andExpect(status().isCreated())
                .andReturn()
                .view();
        String errorText = mvc.perform(
                        get("/api/import-batches/" + staged.id() + "/errors").with(user(tenant)))
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        assertThat(staged.string("errorRows")).as(errorText).isEqualTo("2");
        assertThat(errorText)
                .contains("3,tracking,")
                .contains("4,base_uom_code,\"không có đơn vị tính mã \"\"cai\"\"\"");

        byte[] fixed = xlsx(
                new String[] {"code", "name", "item_type", "base_uom_code", "vat_category"},
                new String[] {"VT1", "Ván gỗ", "RAW_MATERIAL", "KG", "REDUCED"});
        JsonView ok = uploadBytes(tenant, "ITEM", fixed, XLSX)
                .andExpect(status().isCreated())
                .andReturn()
                .view();
        mvc.perform(commit(tenant, ok))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMMITTED"));
        mvc.perform(get("/api/items").with(user(tenant, "masterdata.item:read")))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].code").value("VT1"))
                .andExpect(jsonPath("$.items[0].vatCategory").value("REDUCED"));

        String warehouses = "code,name,org_unit_code\nK1,Kho một," + orgCode + "\nK2,Kho hai,KHONG-CO\n";
        JsonView wh = upload(tenant, "WAREHOUSE", warehouses)
                .andExpect(status().isCreated())
                .andReturn()
                .view();
        assertThat(wh.string("errorRows")).isEqualTo("1");
        String fixedWh = "code,name,type,org_unit_code\nK1,Kho một,STANDARD," + orgCode + "\n";
        JsonView wh2 = upload(tenant, "WAREHOUSE", fixedWh)
                .andExpect(status().isCreated())
                .andReturn()
                .view();
        mvc.perform(commit(tenant, wh2)).andExpect(status().isOk());
        mvc.perform(get("/api/warehouses").with(user(tenant, "masterdata.warehouse:read")))
                .andExpect(jsonPath("$.items.length()").value(1));
    }

    @Test
    void importPermissionIsNotEnoughWithoutThePermissionToCreateTheRecords() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        String csv = "code,name\nKH1,Khách Một\n";

        mvc.perform(uploadRequest("CUSTOMER", csv.getBytes(StandardCharsets.UTF_8), CSV)
                        .with(authentication(TestPrincipals.newUser(tenant, IMPORT))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-API-FORBIDDEN"));
        mvc.perform(uploadRequest("CUSTOMER", csv.getBytes(StandardCharsets.UTF_8), CSV)
                        .with(authentication(TestPrincipals.newUser(tenant, "masterdata.customer:create"))))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/import-batches")
                        .with(authentication(TestPrincipals.newUser(tenant, "masterdata.customer:create"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void structureErrorsAndLimitsAreRejectedWithTheirOwnCodes() throws Exception {
        UUID tenant = TenantFixtures.newTenant();

        upload(tenant, "KHONG-CO", "code,name\nA,B\n")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-PLT-IMPORT-UNKNOWN-KIND"));
        upload(tenant, "CUSTOMER", "code\nA\n")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-PLT-IMPORT-FILE-INVALID"));
        upload(tenant, "CUSTOMER", "")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-PLT-IMPORT-FILE-INVALID"));
        upload(tenant, "CUSTOMER", "code,name\n" + "A,B\n".repeat(6))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-PLT-IMPORT-FILE-INVALID"));
        upload(tenant, "CUSTOMER", "code,name\n" + "KH,tên rất dài\n".repeat(400))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("MEP-API-PAYLOAD-TOO-LARGE"));

        for (int i = 0; i < 4; i++) {
            upload(tenant, "CUSTOMER", "code,name\nKH" + i + ",Tên\n").andExpect(status().isCreated());
        }
        upload(tenant, "CUSTOMER", "code,name\nKH9,Tên\n")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-PLT-IMPORT-TOO-MANY-OPEN"));
    }

    @Test
    void templatesAndKindsAreDownloadableAndOtherPostsStillNeedAnIdempotencyKey() throws Exception {
        UUID tenant = TenantFixtures.newTenant();

        mvc.perform(get("/api/import-kinds").with(user(tenant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].kind")
                        .value(org.hamcrest.Matchers.containsInAnyOrder("CUSTOMER", "SUPPLIER", "ITEM", "WAREHOUSE")));
        mvc.perform(get("/api/import-kinds").with(everything(tenant)))
                .andExpect(status().isOk())
                // Năm loại danh mục của masterdata (có vị trí trong kho), năm phần số dư đầu kỳ của accounting (ADR
                // 0045),
                // tồn đầu kỳ và cấu hình theo kho của inventory, đơn đang dở của sales và purchasing, mười một mẫu của
                // hr, BOM, quy trình và lệnh đang làm của manufacturing, thiết bị và kế hoạch bảo trì của maintenance.
                .andExpect(jsonPath("$.length()").value(31))
                .andExpect(jsonPath("$[?(@.kind=='ITEM')].columns[0].name").value("code"))
                .andExpect(jsonPath("$[?(@.kind=='ITEM')].maxRows").value(5))
                .andExpect(jsonPath("$[?(@.kind=='TIME_PUNCH')].maxRows").value(20000));
        mvc.perform(get("/api/import-templates/CUSTOMER?format=csv").with(user(tenant)))
                .andExpect(status().isOk())
                .andExpect(header().string(
                                "Content-Disposition", org.hamcrest.Matchers.containsString("mau-customer.csv")));
        mvc.perform(get("/api/import-templates/WAREHOUSE").with(user(tenant)))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", XLSX.toString()));
        mvc.perform(get("/api/import-templates/CUSTOMER?format=pdf").with(user(tenant)))
                .andExpect(status().isBadRequest());

        JsonView staged =
                upload(tenant, "CUSTOMER", "code,name\nKH1,Tên\n").andReturn().view();
        mvc.perform(post("/api/import-batches/" + staged.id() + "/commit")
                        .header("If-Match", staged.etag())
                        .with(user(tenant)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-IDEMPOTENCY-KEY-INVALID"));
    }

    @Test
    void onlyTheUploaderCommitsSoNobodyApprovesDataTheyDrafted() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        String csv = "code,name\nNCC1,Nhà cung cấp một\n";
        JsonView staged = upload(tenant, "SUPPLIER", csv)
                .andExpect(status().isCreated())
                .andReturn()
                .view();

        UUID colleague = UUID.randomUUID();
        RequestPostProcessor other = authentication(TestPrincipals.user(
                tenant, colleague, java.util.Set.of("platform.import-batch:post", "masterdata.supplier:create")));
        mvc.perform(post("/api/import-batches/" + staged.id() + "/commit")
                        .header("If-Match", staged.etag())
                        .header("Idempotency-Key", "other-" + staged.id())
                        .with(other))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-API-FORBIDDEN"));

        // Cùng người tải lên nhưng đã mất quyền tạo nhà cung cấp: quyền hai lớp, cũng 403.
        RequestPostProcessor withoutCreate = authentication(
                TestPrincipals.user(tenant, uploaderOf(tenant), java.util.Set.of("platform.import-batch:post")));
        mvc.perform(post("/api/import-batches/" + staged.id() + "/commit")
                        .header("If-Match", staged.etag())
                        .header("Idempotency-Key", "nocreate-" + staged.id())
                        .with(withoutCreate))
                .andExpect(status().isForbidden());

        JsonView committed = new JsonViewHolder(
                        mvc.perform(commit(tenant, staged))
                                .andExpect(status().isOk())
                                .andReturn(),
                        json)
                .view();
        assertThat(committed.string("status")).isEqualTo("COMMITTED");

        // Nhà cung cấp vào DRAFT mang created_by là người tải lên nên chính người đó không duyệt được.
        MvcResult list = mvc.perform(get("/api/suppliers?status=DRAFT")
                        .with(user(tenant, "masterdata.supplier:read", "masterdata.supplier:approve")))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andReturn();
        String supplier = json.readTree(list.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .get("items")
                .get(0)
                .get("id")
                .asString();
        mvc.perform(post("/api/suppliers/" + supplier + "/approve")
                        .header("If-Match", "\"0\"")
                        .header("Idempotency-Key", "approve-" + supplier)
                        .with(user(tenant, "masterdata.supplier:approve")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MEP-MD-SELF-APPROVAL"));
    }

    @Test
    void anotherTenantCannotTouchBatchesOrStagedRows() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID other = TenantFixtures.newTenant();
        JsonView staged = upload(tenant, "CUSTOMER", "code,name\nKH1,Tên\n")
                .andExpect(status().isCreated())
                .andReturn()
                .view();
        UUID batchId = UUID.fromString(staged.id());

        mvc.perform(get("/api/import-batches/" + staged.id() + "/errors").with(user(other)))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/import-batches/" + staged.id() + "/commit")
                        .header("If-Match", staged.etag())
                        .header("Idempotency-Key", "x-" + staged.id())
                        .with(user(other)))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/import-batches/" + staged.id() + "/cancel")
                        .header("If-Match", staged.etag())
                        .header("Idempotency-Key", "y-" + staged.id())
                        .with(user(other)))
                .andExpect(status().isNotFound());

        // Truy vấn viết tay của vùng tạm cũng bị RLS lọc: tenant khác thấy 0 dòng và xóa 0 dòng.
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        assertThat(storedRowCount(other, batchId)).isZero();
        TenantFixtures.runAsTenant(other, () -> tx.executeWithoutResult(s -> rows.deleteAll(batchId)));
        assertThat(storedRowCount(tenant, batchId)).isEqualTo(1);
        // Và không chèn được dòng vào lô của tenant khác (khóa ngoại ghép theo tenant).
        org.junit.jupiter.api.Assertions.assertThrows(
                RuntimeException.class,
                () -> TenantFixtures.runAsTenant(
                        other,
                        () -> tx.executeWithoutResult(s -> rows.insertAll(
                                batchId,
                                java.util.List.of(
                                        new vn.mep.platform.kernel.ImportRecord(2, java.util.Map.of("code", "x"))),
                                java.util.List.of()))));
    }

    @Test
    void twoUploadsOfTheSameFileAtOnceMakeOneBatchAndOneDuplicateError() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        byte[] body = "code,name\nKH1,Tên\n".getBytes(StandardCharsets.UTF_8);

        var outcomes = vn.mep.testsupport.Concurrency.runTogether(
                2,
                java.time.Duration.ofSeconds(60),
                () -> mvc.perform(uploadRequest("CUSTOMER", body, CSV).with(user(tenant)))
                        .andReturn()
                        .getResponse());

        java.util.List<Integer> statuses =
                outcomes.stream().map(o -> o.value().getStatus()).sorted().toList();
        assertThat(statuses).containsExactly(201, 409);
        assertThat(outcomes.stream()
                        .map(o -> o.value())
                        .filter(r -> r.getStatus() == 409)
                        .findFirst()
                        .orElseThrow()
                        .getContentAsString(StandardCharsets.UTF_8))
                .contains("MEP-PLT-IMPORT-DUPLICATE-FILE");
    }

    @Test
    void oversizedCellsAndUnauthorizedUploadsAreRejectedBeforeAnythingIsStored() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        upload(tenant, "CUSTOMER", "code,name\nKH1," + "x".repeat(1200) + "\n")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-PLT-IMPORT-FILE-INVALID"));
        mvc.perform(get("/api/import-batches").with(user(tenant)))
                .andExpect(jsonPath("$.items.length()").value(0));

        // Tải lên mà thiếu quyền bị từ chối trước khi đọc thân (cỡ vượt trần vẫn 403 chứ không 413).
        byte[] huge = new byte[8192];
        mvc.perform(uploadRequest("CUSTOMER", huge, CSV)
                        .with(authentication(TestPrincipals.newUser(tenant, "masterdata.customer:create"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void batchesOfAKindTheViewerCannotCreateDoNotExistForThem() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        JsonView customers = upload(tenant, "CUSTOMER", "code,name,tax_code\nKH1,Tên,12\n")
                .andReturn()
                .view();
        JsonView suppliers =
                upload(tenant, "SUPPLIER", "code,name\nN1,Tên\n").andReturn().view();
        RequestPostProcessor buyer = authentication(
                TestPrincipals.newUser(tenant, IMPORT[0], IMPORT[1], IMPORT[3], "masterdata.supplier:create"));

        mvc.perform(get("/api/import-batches").with(buyer))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(suppliers.id()))
                .andExpect(jsonPath("$.items[0].createdBy")
                        .value(uploaderOf(tenant).toString()));
        mvc.perform(get("/api/import-batches?kind=CUSTOMER").with(buyer))
                .andExpect(jsonPath("$.totalItems").value(0));
        mvc.perform(get("/api/import-batches?kind=CUSTOMER&status=STAGED").with(user(tenant)))
                .andExpect(jsonPath("$.totalItems").value(1));
        mvc.perform(get("/api/import-batches?status=COMMITTED").with(user(tenant)))
                .andExpect(jsonPath("$.totalItems").value(0));
        for (String path : java.util.List.of("", "/errors", "/issues")) {
            mvc.perform(get("/api/import-batches/" + customers.id() + path).with(buyer))
                    .andExpect(status().isNotFound());
        }
        mvc.perform(cancel(customers).with(buyer)).andExpect(status().isNotFound());
        // Lô của đồng nghiệp cùng quyền thì hủy được (người tải nghỉ việc).
        mvc.perform(cancel(suppliers).with(buyer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void issuesMatchTheErrorFileAndArePaged() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        JsonView batch = upload(tenant, "CUSTOMER", "code,name,tax_code\nKH0,Không,12\nKH2,,\nKH1,Một,\nKH1,Hai,\n")
                .andReturn()
                .view();
        String file = mvc.perform(
                        get("/api/import-batches/" + batch.id() + "/errors").with(user(tenant)))
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);

        tools.jackson.databind.JsonNode all = json.readTree(
                mvc.perform(get("/api/import-batches/" + batch.id() + "/issues").with(user(tenant)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.items[0].rowNo").value(2))
                        .andExpect(jsonPath("$.items[0].column").value("tax_code"))
                        .andExpect(jsonPath("$.items[0].value").value("12"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8));
        assertThat(all.get("items")).hasSize(3);
        assertThat(file.strip().lines().count()).isEqualTo(4);
        for (tools.jackson.databind.JsonNode issue : all.get("items")) {
            assertThat(file)
                    .contains(issue.get("rowNo").asInt() + ","
                            + issue.get("column").asString() + ",")
                    .contains(issue.get("message").asString().replace("\"", "\"\""));
        }
        mvc.perform(get("/api/import-batches/" + batch.id() + "/issues?page=1&size=2")
                        .with(user(tenant)))
                .andExpect(jsonPath("$.totalItems").value(3))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].rowNo").value(5));
        mvc.perform(cancel(batch).with(user(tenant))).andExpect(status().isOk());
        mvc.perform(get("/api/import-batches/" + batch.id() + "/issues").with(user(tenant)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-PLT-IMPORT-NOT-STAGED"));
    }

    @Test
    void theContentOfAContractFileNeedsTheSecondFactorButTheBatchIsStillListed() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        JsonView customers =
                upload(tenant, "CUSTOMER", "code,name\nKH1,Tên\n").andReturn().view();
        // Dựng một lô hợp đồng bằng cách đổi loại: nội dung không quan trọng, chỉ xét ai đọc được.
        vn.mep.testsupport.MepPostgres.jdbcAsSuperuser()
                .update("update plt.import_batch set kind = 'CONTRACT' where id = ?", UUID.fromString(customers.id()));
        RequestPostProcessor staff = authentication(TestPrincipals.userWithoutMfa(
                tenant, UUID.randomUUID(), "platform.import-batch:read", "hr.contract:create"));

        mvc.perform(get("/api/import-kinds").with(staff))
                .andExpect(jsonPath("$[*].kind").value(org.hamcrest.Matchers.contains("CONTRACT")));
        mvc.perform(get("/api/import-batches/" + customers.id()).with(staff)).andExpect(status().isOk());
        for (String path : java.util.List.of("/errors", "/issues")) {
            mvc.perform(get("/api/import-batches/" + customers.id() + path).with(staff))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("MEP-PLT-MFA-REQUIRED"));
        }
    }

    @Test
    void everySampleRoleImportsExactlyTheKindsItMayCreate() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        java.util.Map<String, java.util.Set<String>> expected = java.util.Map.of(
                "Quản trị doanh nghiệp",
                java.util.Set.of("ITEM", "ITEM_BARCODE", "WAREHOUSE", "LOCATION"),
                "Nhân viên bán hàng",
                java.util.Set.of("CUSTOMER", "OPENING_SALES_ORDER", "OPENING_STOCK"),
                "Nhân viên mua hàng",
                java.util.Set.of("SUPPLIER", "OPENING_PURCHASE_ORDER", "OPENING_STOCK"),
                "Thủ kho",
                java.util.Set.of("LOCATION", "ITEM_WAREHOUSE_SETTING", "OPENING_STOCK"),
                "Quản đốc, kế hoạch",
                java.util.Set.of(
                        "BOM",
                        "ROUTING",
                        "OPENING_PRODUCTION_ORDER",
                        "OPENING_STOCK",
                        "TIMESHEET",
                        "SHIFT_ASSIGNMENT",
                        "LEAVE_ENTITLEMENT"),
                "Nhân viên bảo trì",
                java.util.Set.of("EQUIPMENT", "MAINTENANCE_PLAN"),
                "Nhân sự",
                java.util.Set.of(
                        "EMPLOYEE",
                        "EMPLOYEE_PROFILE",
                        "DEPENDENT",
                        "CONTRACT",
                        "TIMESHEET",
                        "LEAVE_ENTITLEMENT",
                        "SHIFT_ASSIGNMENT",
                        "TIME_CARD",
                        "TIME_PUNCH",
                        "PAY_INPUT",
                        "TAX_OPENING"),
                "Kế toán viên",
                java.util.Set.of(
                        "OPENING_ACCOUNT",
                        "OPENING_OPEN_ITEM",
                        "OPENING_FIXED_ASSET",
                        "OPENING_DEFERRED_EXPENSE",
                        "OPENING_WIP"));
        for (DefaultRoleTemplates.Template role : DefaultRoleTemplates.ALL) {
            var response = mvc.perform(get("/api/import-kinds")
                            .with(authentication(TestPrincipals.newUser(
                                    tenant, role.permissions().toArray(String[]::new)))))
                    .andReturn()
                    .getResponse();
            java.util.Set<String> wanted = expected.get(role.name());
            if (wanted == null) {
                assertThat(response.getStatus()).as(role.name()).isEqualTo(403);
                continue;
            }
            java.util.Set<String> kinds = new java.util.HashSet<>();
            json.readTree(response.getContentAsString(StandardCharsets.UTF_8))
                    .forEach(k -> kinds.add(k.get("kind").asString()));
            assertThat(kinds).as(role.name()).isEqualTo(wanted);
        }
    }

    // ---------------------------------------------------------------- công cụ

    /** Người giữ quyền của mọi vai trò mẫu: thấy đủ các loại tệp. */
    private static RequestPostProcessor everything(UUID tenant) {
        String[] codes = DefaultRoleTemplates.ALL.stream()
                .flatMap(role -> role.permissions().stream())
                .distinct()
                .toArray(String[]::new);
        return authentication(TestPrincipals.newUser(tenant, codes));
    }

    private static MockHttpServletRequestBuilder cancel(JsonView batch) {
        return post("/api/import-batches/" + batch.id() + "/cancel")
                .header("If-Match", batch.etag())
                .header("Idempotency-Key", UUID.randomUUID().toString());
    }

    private int storedRowCount(UUID asTenant, UUID batchId) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        Integer count = TenantFixtures.asTenant(
                asTenant, () -> tx.execute(s -> rows.load(batchId).size()));
        return count == null ? -1 : count;
    }

    private static RequestPostProcessor user(UUID tenant, String... extra) {
        String[] all = new String[IMPORT.length + extra.length + 4];
        System.arraycopy(IMPORT, 0, all, 0, IMPORT.length);
        System.arraycopy(extra, 0, all, IMPORT.length, extra.length);
        String[] kinds = {
            "masterdata.customer:create",
            "masterdata.supplier:create",
            "masterdata.item:create",
            "masterdata.warehouse:create"
        };
        System.arraycopy(kinds, 0, all, IMPORT.length + extra.length, 4);
        return authentication(TestPrincipals.user(tenant, uploaderOf(tenant), all));
    }

    /** Người dùng cố định của tenant: người tải lên và người ghi phải là cùng một người (ADR 0030). */
    private static UUID uploaderOf(UUID tenant) {
        return new UUID(tenant.getMostSignificantBits(), 1L);
    }

    private static MockHttpServletRequestBuilder uploadRequest(String kind, byte[] body, MediaType type) {
        return post("/api/import-batches")
                .param("kind", kind)
                .param("fileName", "tệp.csv")
                .contentType(type)
                .content(body);
    }

    private Result upload(UUID tenant, String kind, String csv) throws Exception {
        return uploadBytes(tenant, kind, csv.getBytes(StandardCharsets.UTF_8), CSV);
    }

    private Result uploadBytes(UUID tenant, String kind, byte[] body, MediaType type) throws Exception {
        return new Result(mvc.perform(uploadRequest(kind, body, type).with(user(tenant))), json);
    }

    private static MockHttpServletRequestBuilder commit(UUID tenant, JsonView batch) {
        return post("/api/import-batches/" + batch.id() + "/commit")
                .header("If-Match", batch.etag())
                .header("Idempotency-Key", "commit-" + batch.id())
                .with(user(tenant));
    }

    private static byte[] xlsx(String[] header, String[]... rows) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (Workbook workbook = new Workbook(out, "test", "1.0")) {
            Worksheet sheet = workbook.newWorksheet("Nhập");
            for (int c = 0; c < header.length; c++) {
                sheet.value(0, c, header[c]);
            }
            for (int r = 0; r < rows.length; r++) {
                for (int c = 0; c < rows[r].length; c++) {
                    sheet.value(r + 1, c, rows[r][c]);
                }
            }
        }
        return out.toByteArray();
    }

    /** Kết quả {@code perform}: nối {@code andExpect} như {@code ResultActions} và đọc lại lô trả về. */
    private static final class Result {
        private final org.springframework.test.web.servlet.ResultActions actions;
        private final ObjectMapper json;

        Result(org.springframework.test.web.servlet.ResultActions actions, ObjectMapper json) {
            this.actions = actions;
            this.json = json;
        }

        Result andExpect(org.springframework.test.web.servlet.ResultMatcher matcher) throws Exception {
            actions.andExpect(matcher);
            return this;
        }

        JsonViewHolder andReturn() throws Exception {
            MvcResult result = actions.andReturn();
            return new JsonViewHolder(result, json);
        }
    }

    private record JsonViewHolder(MvcResult result, ObjectMapper json) {
        JsonView view() throws Exception {
            return new JsonView(
                    json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)),
                    result.getResponse().getHeader("ETag"));
        }
    }

    private record JsonView(tools.jackson.databind.JsonNode node, String etag) {
        String id() {
            return node.get("id").asString();
        }

        String string(String field) {
            return node.get(field).asString();
        }
    }
}
