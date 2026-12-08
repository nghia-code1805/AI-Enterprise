package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.newIdempotencyKey;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jwt.JWTClaimsSet;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.kernel.Ids;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.sample.ChangeFeedProbeController;
import vn.mep.testsupport.sample.ChangeFeedProbeService;
import vn.mep.testsupport.security.LocalJwtIssuer;

/**
 * {@code GET /api/updates} qua HTTP với JWT thật của {@link LocalJwtIssuer} (ADR 0007, ADR 0014): đi qua {@code JwtDecoder},
 * {@code TenantContextFilter} và {@code UpdatesService} trên PostgreSQL. Không token là 401, token client dịch vụ (không có
 * tenant) là 403, {@code since} sai dạng là 400 ở field {@code since}, {@code since} rỗng như vắng, và phiên bản ra là chuỗi.
 * <p>
 * Lớp này cũng kiểm lỗi của change feed ở <b>commit</b> (trigger cấp {@code seq} chờ khóa advisory theo tenant quá
 * {@code lock_timeout}, 55P03): dù commit nằm ở bộ lọc {@code Idempotency-Key} ({@code POST}) hay ở service
 * {@code @Transactional} thường ({@code PUT}), phản hồi là 503 {@code MEP-API-BUSY} và không dòng nào được ghi. Khóa được giữ từ một
 * kết nối khác; {@code lock_timeout} đặt 1 giây cho nhanh.
 * <p>
 * Mọi IT dùng chung một database: mỗi test dùng tenant ngẫu nhiên của riêng mình.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "mep.db.lock-timeout=1s")
@Import({ChangeFeedProbeService.class, ChangeFeedProbeController.class})
class UpdatesApiIT {

    private static final String UPDATES = "/api/updates";
    private static final String VOUCHER = "tst.sample_voucher";
    private static final String ORDER = "tst.sample_order";

    @Autowired
    MockMvc mvc;

    @Autowired
    MutableClock clock;

    @Autowired
    PlatformApi platformApi;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JdbcClient jdbc;

    @DynamicPropertySource
    static void localIssuer(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", LocalJwtIssuer::issuer);
    }

    @Test
    void requestWithoutTokenIsUnauthorized() throws Exception {
        mvc.perform(get(UPDATES))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("MEP-API-UNAUTHENTICATED"));
    }

    /** Token của client dịch vụ không có tenant và không phải người dùng: không có change feed để trả, nên 403. */
    @Test
    void serviceClientTokenIsForbidden() throws Exception {
        String token = LocalJwtIssuer.sign(LocalJwtIssuer.validClaims(
                        clock.instant(),
                        UUID.randomUUID().toString(),
                        UUID.randomUUID().toString())
                .claim("tenant_id", null)
                .claim("azp", "mep-integration")
                .build());

        mvc.perform(get(UPDATES).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("MEP-API-FORBIDDEN"))
                .andExpect(jsonPath("$.traceId", matchesPattern("^[0-9a-f]{32}$")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "-1", "1.5", "1e3", "+5", "0x10", "1234567890123456789", "12 34"})
    void malformedSinceIsBadRequestOnFieldSince(String since) throws Exception {
        mvc.perform(get(UPDATES)
                        .param("since", since)
                        .header(HttpHeaders.AUTHORIZATION, bearer(TenantFixtures.newTenant())))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("MEP-API-INVALID-PARAMETER"))
                .andExpect(jsonPath("$.errors[0].field").value("since"))
                .andExpect(jsonPath("$.traceId", matchesPattern("^[0-9a-f]{32}$")));
    }

    /** {@code since=} (rỗng) là lần hỏi đầu, như vắng tham số: trả phiên bản hiện tại, không có thay đổi. */
    @Test
    void emptySinceBehavesLikeAbsent() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        notify(tenant, VOUCHER, Ids.newId());

        String absent = mvc.perform(get(UPDATES).header(HttpHeaders.AUTHORIZATION, bearer(tenant)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String emptySince = mvc.perform(
                        get(UPDATES).param("since", "").header(HttpHeaders.AUTHORIZATION, bearer(tenant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reset").value(false))
                .andExpect(jsonPath("$.hasMore").value(false))
                .andExpect(jsonPath("$.changes", empty()))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(emptySince).isEqualTo(absent);
    }

    /**
     * Đầu–cuối: hỏi lần đầu lấy phiên bản (chuỗi), tenant báo thay đổi, hỏi lại với phiên bản đó thì nhận id gom theo topic và một
     * phiên bản mới (cũng là chuỗi); hỏi tiếp với phiên bản mới thì rỗng. Tenant khác không thấy gì.
     */
    @Test
    void returnsChangesGroupedByTopicWithStringVersion() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID otherTenant = TenantFixtures.newTenant();
        UUID v1 = Ids.newId();
        UUID o1 = Ids.newId();
        UUID v2 = Ids.newId();

        String first = mvc.perform(get(UPDATES).header(HttpHeaders.AUTHORIZATION, bearer(tenant)))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.version", instanceOf(String.class)))
                .andExpect(jsonPath("$.reset").value(false))
                .andExpect(jsonPath("$.hasMore").value(false))
                .andExpect(jsonPath("$.changes", empty()))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String versionOfOther = JsonPath.read(
                mvc.perform(get(UPDATES).header(HttpHeaders.AUTHORIZATION, bearer(otherTenant)))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(),
                "$.version");
        String version = JsonPath.read(first, "$.version");

        notify(tenant, VOUCHER, v1);
        notify(tenant, ORDER, o1);
        notify(tenant, VOUCHER, v2);

        String second = mvc.perform(
                        get(UPDATES).param("since", version).header(HttpHeaders.AUTHORIZATION, bearer(tenant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version", instanceOf(String.class)))
                .andExpect(jsonPath("$.reset").value(false))
                .andExpect(jsonPath("$.hasMore").value(false))
                .andExpect(jsonPath("$.changes.length()").value(2))
                .andExpect(jsonPath("$.changes[0].topic").value(VOUCHER))
                .andExpect(jsonPath("$.changes[0].ids", contains(v1.toString(), v2.toString())))
                .andExpect(jsonPath("$.changes[1].topic").value(ORDER))
                .andExpect(jsonPath("$.changes[1].ids", contains(o1.toString())))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String newVersion = JsonPath.read(second, "$.version");

        mvc.perform(get(UPDATES).param("since", newVersion).header(HttpHeaders.AUTHORIZATION, bearer(tenant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(newVersion))
                .andExpect(jsonPath("$.changes", empty()));
        mvc.perform(get(UPDATES).param("since", versionOfOther).header(HttpHeaders.AUTHORIZATION, bearer(otherTenant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reset").value(false))
                .andExpect(jsonPath("$.changes", empty()));
    }

    /** Tenant lấy từ token, không từ query hay header: {@code tenantId} do client gửi bị bỏ qua. */
    @Test
    void tenantComesFromTokenNotFromRequest() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID otherTenant = TenantFixtures.newTenant();
        String version = JsonPath.read(
                mvc.perform(get(UPDATES).header(HttpHeaders.AUTHORIZATION, bearer(tenant)))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(),
                "$.version");
        notify(otherTenant, VOUCHER, Ids.newId());

        MockHttpServletRequestBuilder request = get(UPDATES)
                .param("since", version)
                .param("tenantId", otherTenant.toString())
                .header("X-Tenant-Id", otherTenant.toString())
                .header(HttpHeaders.AUTHORIZATION, bearer(tenant));

        mvc.perform(request).andExpect(status().isOk()).andExpect(jsonPath("$.changes", empty()));
    }

    /**
     * Hỏi với phiên bản ở tương lai (máy chủ chưa từng cấp giá trị đó) thì {@code reset}. Chỉ phát hiện được khi {@code since}
     * vẫn lớn hơn phiên bản hiện tại; khôi phục database về bản cũ mà seq đã đuổi kịp {@code since} thì chưa phát hiện (ADR 0017).
     */
    @Test
    void futureSinceIsReset() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        notify(tenant, VOUCHER, Ids.newId());

        mvc.perform(get(UPDATES).param("since", "999999999999999999").header(HttpHeaders.AUTHORIZATION, bearer(tenant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reset").value(true))
                .andExpect(jsonPath("$.changes", empty()))
                .andExpect(jsonPath("$.version", instanceOf(String.class)));
    }

    /** Mẫu {@code ^[0-9]{1,18}$}: số 0 đứng đầu và đúng 18 chữ số đều hợp lệ (vừa {@code long}). */
    @ParameterizedTest
    @ValueSource(strings = {"0", "007", "000000000000000000", "000000000000000042", "999999999999999999"})
    void leadingZerosAndEighteenDigitsAreAccepted(String since) throws Exception {
        mvc.perform(get(UPDATES)
                        .param("since", since)
                        .header(HttpHeaders.AUTHORIZATION, bearer(TenantFixtures.newTenant())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version", instanceOf(String.class)))
                .andExpect(jsonPath("$.changes", empty()));
    }

    /** Số 0 đứng đầu chỉ là cách viết: {@code since=000<V>} là cùng một phiên bản với {@code since=<V>}. */
    @Test
    void sinceWithLeadingZerosIsTheSameNumber() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        notify(tenant, VOUCHER, Ids.newId());
        String version = JsonPath.read(
                mvc.perform(get(UPDATES).header(HttpHeaders.AUTHORIZATION, bearer(tenant)))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(),
                "$.version");
        UUID later = Ids.newId();
        notify(tenant, VOUCHER, later);

        mvc.perform(get(UPDATES).param("since", "000" + version).header(HttpHeaders.AUTHORIZATION, bearer(tenant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reset").value(false))
                .andExpect(jsonPath("$.changes.length()").value(1))
                .andExpect(jsonPath("$.changes[0].ids", contains(later.toString())));
    }

    /**
     * {@code POST} trong transaction bao request của bộ lọc {@code Idempotency-Key}: khóa change feed của tenant đang bị giữ nên
     * trigger quá {@code lock_timeout} ngay lúc bộ lọc commit. Phải ra 503 {@code MEP-API-BUSY}, không ghi dòng nào và không lưu
     * khóa; sau khi hết nghẽn gửi lại <b>cùng khóa</b> thì xử lý bình thường.
     */
    @Test
    void commitTimeoutOnChangeFeedLockInPostIsBusy() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID entity = Ids.newId();
        String key = newIdempotencyKey();
        String uri = ChangeFeedProbeController.BASE_PATH + "?id=" + entity;

        try (Connection ignored = holdFeedLock(tenant)) {
            mvc.perform(postJson(uri, "{}", key).header(HttpHeaders.AUTHORIZATION, bearer(tenant)))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("MEP-API-BUSY"))
                    .andExpect(jsonPath("$.traceId", matchesPattern("^[0-9a-f]{32}$")))
                    .andExpect(content().string(not(containsString("advisory"))));
        }
        assertThat(feedRows(tenant, entity)).isZero();

        mvc.perform(postJson(uri, "{}", key).header(HttpHeaders.AUTHORIZATION, bearer(tenant)))
                .andExpect(status().isOk());
        assertThat(feedRows(tenant, entity)).isEqualTo(1);
    }

    /** Như trên nhưng {@code PUT} qua service {@code @Transactional} thường: commit nằm ở service, lỗi đi qua advice của MVC. */
    @Test
    void commitTimeoutOnChangeFeedLockInPlainServiceTransactionIsBusy() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        UUID entity = Ids.newId();
        String uri = ChangeFeedProbeController.BASE_PATH + "?id=" + entity;

        try (Connection ignored = holdFeedLock(tenant)) {
            mvc.perform(put(uri).header(HttpHeaders.AUTHORIZATION, bearer(tenant)))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("MEP-API-BUSY"))
                    .andExpect(jsonPath("$.traceId", matchesPattern("^[0-9a-f]{32}$")))
                    .andExpect(content().string(not(containsString("advisory"))));
        }
        assertThat(feedRows(tenant, entity)).isZero();

        mvc.perform(put(uri).header(HttpHeaders.AUTHORIZATION, bearer(tenant))).andExpect(status().isOk());
        assertThat(feedRows(tenant, entity)).isEqualTo(1);
    }

    /**
     * Giữ khóa advisory theo tenant của change feed từ một kết nối khác (khóa mức phiên, nhả khi đóng kết nối): mọi transaction
     * của tenant đó có báo thay đổi sẽ chờ ở trigger lúc commit.
     */
    private static Connection holdFeedLock(UUID tenant) throws SQLException {
        Connection connection =
                MepPostgres.jdbcAs(MepPostgres.APP).getDataSource().getConnection();
        try (PreparedStatement statement =
                connection.prepareStatement("select pg_advisory_lock(hashtextextended(cast(? as text), 0))")) {
            statement.setString(1, "mep:change_feed:" + tenant);
            statement.execute();
        } catch (SQLException | RuntimeException failure) {
            connection.close();
            throw failure;
        }
        return connection;
    }

    /** Số dòng change feed của đối tượng, đọc dưới RLS của {@code tenant}. */
    private long feedRows(UUID tenant, UUID entity) {
        Long count = TenantFixtures.asTenant(
                tenant,
                () -> tx.execute(status -> jdbc.sql("select count(*) from plt.change_feed where entity_id = :id")
                        .param("id", entity)
                        .query(Long.class)
                        .single()));
        return count == null ? 0 : count;
    }

    private void notify(UUID tenant, String topic, UUID entity) {
        TenantFixtures.runAsTenant(
                tenant, () -> tx.executeWithoutResult(status -> platformApi.notifyChange(topic, entity)));
    }

    /** Header {@code Authorization} với JWT của một người dùng mới thuộc {@code tenant} (đồng hồ của token là đồng hồ test). */
    private String bearer(UUID tenant) {
        JWTClaimsSet claims = LocalJwtIssuer.validClaims(
                        clock.instant(), UUID.randomUUID().toString(), tenant.toString())
                .build();
        return "Bearer " + LocalJwtIssuer.sign(claims);
    }
}
