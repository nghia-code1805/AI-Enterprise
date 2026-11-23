package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.TENANT_B;
import static vn.mep.testsupport.TenantFixtures.asTenant;

import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.sample.SampleDocument;
import vn.mep.testsupport.sample.SampleDocumentController;
import vn.mep.testsupport.sample.SampleDocumentRepository;
import vn.mep.testsupport.sample.SampleDocumentService;
import vn.mep.testsupport.security.WithMepUser;

/**
 * Phân trang qua HTTP thật trên PostgreSQL (ADR 0014): offset có sort theo danh sách cho phép, khóa phụ {@code id} để các
 * trang không trùng, không sót khi giá trị sắp xếp bằng nhau; keyset theo {@code id} với cursor mờ đục; lỗi tham số là 400
 * {@code MEP-API-INVALID-PARAMETER}. Cách ly tenant là của RLS: dòng của tenant B không bao giờ xuất hiện.
 * <p>
 * Mọi IT dùng chung một database: mỗi test sinh tiền tố mã riêng và chỉ tìm theo tiền tố đó.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
@Import({SampleDocumentService.class, SampleDocumentController.class})
@WithMepUser(permissions = "tst.sample:read")
class PaginationIT {

    private static final String PAGE = "/api/test/sample-documents/page";
    private static final String FEED = "/api/test/sample-documents/feed";

    @Autowired
    MockMvc mvc;

    @Autowired
    SampleDocumentRepository repository;

    /** Tenant A có 5 chứng từ, ba trong đó cùng {@code amount} 100; tenant B có thêm một chứng từ cùng tiền tố. */
    private Seed seed() {
        String prefix = "P" + UUID.randomUUID().toString().substring(0, 8);
        BigDecimal[] amounts = {
            new BigDecimal("300"),
            new BigDecimal("100"),
            new BigDecimal("100"),
            new BigDecimal("100"),
            new BigDecimal("200")
        };
        List<String> codes = new ArrayList<>();
        for (int i = 0; i < amounts.length; i++) {
            String code = prefix + "-" + (i + 1);
            BigDecimal amount = amounts[i];
            codes.add(code);
            asTenant(TENANT_A, () -> repository.save(new SampleDocument(code, amount)));
        }
        String codeOfB = prefix + "-B";
        asTenant(TENANT_B, () -> repository.save(new SampleDocument(codeOfB, new BigDecimal("100"))));
        return new Seed(prefix, List.copyOf(codes), codeOfB);
    }

    @Test
    void pagesAreStableWhenSortValuesTie() throws Exception {
        Seed seed = seed();
        List<String> codes = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        List<BigDecimal> amounts = new ArrayList<>();

        for (int page = 0; page < 3; page++) {
            String body = bodyOf(
                    pageRequest(seed).param("sort", "amount").param("size", "2").param("page", String.valueOf(page)));
            codes.addAll(JsonPath.<List<String>>read(body, "$.items[*].code"));
            ids.addAll(JsonPath.<List<String>>read(body, "$.items[*].id"));
            JsonPath.<List<String>>read(body, "$.items[*].amount").forEach(a -> amounts.add(new BigDecimal(a)));
        }

        assertThat(codes).containsExactlyInAnyOrderElementsOf(seed.codes()).doesNotHaveDuplicates();
        for (int i = 1; i < amounts.size(); i++) {
            assertThat(amounts.get(i)).isGreaterThanOrEqualTo(amounts.get(i - 1));
            if (amounts.get(i).compareTo(amounts.get(i - 1)) == 0) {
                // UUID dạng chữ thường có độ dài cố định nên so chuỗi trùng với so byte không dấu của PostgreSQL.
                assertThat(ids.get(i)).isGreaterThan(ids.get(i - 1));
            }
        }
    }

    @Test
    void pageResultReportsTotals() throws Exception {
        Seed seed = seed();

        mvc.perform(pageRequest(seed).param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.totalItems").value(5))
                .andExpect(jsonPath("$.totalPages").value(3))
                .andExpect(jsonPath("$.items.length()").value(2))
                // sort mặc định của endpoint là code,asc
                .andExpect(jsonPath("$.items[0].code").value(seed.codes().get(0)))
                .andExpect(jsonPath("$.items[1].code").value(seed.codes().get(1)))
                // tiền là chuỗi, phiên bản là số (ADR 0014)
                .andExpect(jsonPath("$.items[0].amount").value("300"))
                .andExpect(jsonPath("$.items[0].version").value(0));

        mvc.perform(pageRequest(seed).param("size", "2").param("page", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].code").value(seed.codes().get(4)));
    }

    @Test
    void defaultPageSizeIsTwenty() throws Exception {
        Seed seed = seed();

        mvc.perform(pageRequest(seed))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.items.length()").value(5));
    }

    @Test
    void sizeAboveMaximumIsRejected() throws Exception {
        Seed seed = seed();

        mvc.perform(pageRequest(seed).param("size", "201"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("MEP-API-INVALID-PARAMETER"))
                .andExpect(jsonPath("$.errors[*].field", hasItem("size")));
    }

    /** {@code page × size} vượt {@code Integer.MAX_VALUE} là 400 lỗi field {@code page}, không phải 500 từ Spring Data. */
    @Test
    void pageBeyondTheOffsetLimitIsRejected() throws Exception {
        Seed seed = seed();

        mvc.perform(pageRequest(seed).param("page", "11000000").param("size", "200"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("MEP-API-INVALID-PARAMETER"))
                .andExpect(jsonPath("$.errors[0].field").value("page"));

        mvc.perform(pageRequest(seed).param("page", "2147483647"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("page"));
    }

    @Test
    void sortOnUnlistedPropertyIsRejected() throws Exception {
        Seed seed = seed();

        mvc.perform(pageRequest(seed).param("sort", "tenantId"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("MEP-API-INVALID-PARAMETER"))
                .andExpect(jsonPath("$.errors[0].field").value("sort"))
                .andExpect(jsonPath("$.errors[0].message")
                        .value("Không sắp xếp theo 'tenantId' được; chỉ nhận: amount, code, createdAt"));
    }

    @Test
    void feedWalksAllRowsWithCursorAndStops() throws Exception {
        Seed seed = seed();
        List<String> codes = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        List<Integer> pageSizes = new ArrayList<>();
        String cursor = null;

        do {
            MockHttpServletRequestBuilder request =
                    get(FEED).param("codePrefix", seed.prefix()).param("size", "2");
            if (cursor != null) {
                request.param("cursor", cursor);
            }
            String body = bodyOf(request);
            List<String> pageCodes = JsonPath.read(body, "$.items[*].code");
            codes.addAll(pageCodes);
            ids.addAll(JsonPath.<List<String>>read(body, "$.items[*].id"));
            pageSizes.add(pageCodes.size());
            cursor = JsonPath.read(body, "$.nextCursor");
        } while (cursor != null);

        assertThat(pageSizes).containsExactly(2, 2, 1);
        assertThat(codes).containsExactlyInAnyOrderElementsOf(seed.codes()).doesNotHaveDuplicates();
        for (int i = 1; i < ids.size(); i++) {
            assertThat(ids.get(i)).isGreaterThan(ids.get(i - 1));
        }
    }

    @Test
    void feedReturnsEverythingWithoutCursorWhenSizeIsLargeEnough() throws Exception {
        Seed seed = seed();

        mvc.perform(get(FEED).param("codePrefix", seed.prefix()).param("size", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(5))
                .andExpect(jsonPath("$.nextCursor").isEmpty());
    }

    @Test
    void badCursorIsRejected() throws Exception {
        Seed seed = seed();

        mvc.perform(get(FEED).param("codePrefix", seed.prefix()).param("cursor", "!!"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("MEP-API-INVALID-PARAMETER"))
                .andExpect(jsonPath("$.errors[0].field").value("cursor"));
    }

    @Test
    void otherTenantRowsNeverAppear() throws Exception {
        Seed seed = seed();

        String everyPage = bodyOf(pageRequest(seed).param("size", "200"));
        String everyFeedRow =
                bodyOf(get(FEED).param("codePrefix", seed.prefix()).param("size", "200"));

        assertThat(JsonPath.<List<String>>read(everyPage, "$.items[*].code")).doesNotContain(seed.codeOfOtherTenant());
        assertThat(JsonPath.<List<String>>read(everyFeedRow, "$.items[*].code"))
                .doesNotContain(seed.codeOfOtherTenant());
        assertThat(JsonPath.<Integer>read(everyPage, "$.totalItems")).isEqualTo(5);
        assertThat(JsonPath.<List<String>>read(everyPage, "$.items[*].tenantId"))
                .containsOnly(TENANT_A.toString());
    }

    private static MockHttpServletRequestBuilder pageRequest(Seed seed) {
        return get(PAGE).param("codePrefix", seed.prefix());
    }

    private String bodyOf(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }

    /** Dữ liệu của một test: tiền tố mã riêng, mã 5 chứng từ tenant A theo thứ tự tạo, và mã chứng từ tenant B. */
    private record Seed(String prefix, List<String> codes, String codeOfOtherTenant) {}
}
