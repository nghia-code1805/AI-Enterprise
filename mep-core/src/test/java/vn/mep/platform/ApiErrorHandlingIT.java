package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.USER_A;
import static vn.mep.testsupport.TenantFixtures.asTenant;
import static vn.mep.testsupport.web.ApiRequests.newIdempotencyKey;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import com.jayway.jsonpath.JsonPath;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.DispatcherType;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.internal.web.ApiProblems;
import vn.mep.platform.internal.web.TraceIds;
import vn.mep.platform.internal.web.idempotency.IdempotencyRecord;
import vn.mep.platform.internal.web.idempotency.IdempotencyRecordRepository;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.security.WithMepUser;
import vn.mep.testsupport.web.ErrorProbeController;

/**
 * Mọi lỗi của API thành thân {@code ProblemDetail} (RFC 9457, ADR 0014) qua chuỗi filter và Spring MVC thật: mã
 * {@code MEP-API-*} ổn định, {@code detail} và {@code errors[]} tiếng Việt, {@code traceId} 32 hex, và không lộ tên
 * lớp, thông điệp gốc của ngoại lệ hay tên ràng buộc database. Lỗi nằm trong controller đi qua
 * {@code ApiExceptionHandler}; lỗi tới {@code /error} (lần chuyển ERROR của container) đi qua
 * {@code ApiErrorController}.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
@Import(ErrorProbeController.class)
@WithMepUser
class ApiErrorHandlingIT {

    private static final String PROBE = "/api/test/errors";
    private static final String VALIDATED = PROBE + "/validated";

    @Autowired
    MockMvc mvc;

    @Autowired
    MeterRegistry meters;

    @Autowired
    IdempotencyRecordRepository records;

    @Autowired
    TransactionTemplate tx;

    @Test
    void validationErrorListsFieldsInVietnamese() throws Exception {
        expectProblem(
                        mvc.perform(postJson(VALIDATED, "{\"name\":\" \",\"amount\":\"1\"}")),
                        CommonErrorCode.VALIDATION,
                        VALIDATED)
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].field").value("name"))
                .andExpect(jsonPath("$.errors[0].message").value("không được để trống"))
                .andExpect(jsonPath("$.detail").value("Dữ liệu gửi lên có 1 lỗi, xem chi tiết ở từng ô."));
    }

    /** Thông điệp kiểm tra dữ liệu chỉ có bản tiếng Việt: client xin tiếng Anh vẫn nhận tiếng Việt. */
    @Test
    void validationMessagesStayVietnameseWhateverAcceptLanguage() throws Exception {
        MockHttpServletRequestBuilder request =
                postJson(VALIDATED, "{\"name\":\" \",\"amount\":\"1\"}").header(HttpHeaders.ACCEPT_LANGUAGE, "en-US");

        expectProblem(mvc.perform(request), CommonErrorCode.VALIDATION, VALIDATED)
                .andExpect(jsonPath("$.errors[0].field").value("name"))
                .andExpect(jsonPath("$.errors[0].message").value("không được để trống"));
    }

    @Test
    void unknownFieldIsRejected() throws Exception {
        String body = "{\"name\":\"Ghế G01\",\"amount\":\"1\",\"tenantId\":\"0193a000-0000-7000-8000-00000000000b\"}";

        expectProblem(mvc.perform(postJson(VALIDATED, body)), CommonErrorCode.MALFORMED_BODY, VALIDATED)
                .andExpect(jsonPath("$.errors[0].field").value("tenantId"))
                .andExpect(jsonPath("$.errors[0].message").value("Trường không được hỗ trợ"));
    }

    @Test
    void wrongTypeNamesTheField() throws Exception {
        expectProblem(
                        mvc.perform(postJson(VALIDATED, "{\"name\":\"Ghế G01\",\"amount\":\"abc\"}")),
                        CommonErrorCode.MALFORMED_BODY,
                        VALIDATED)
                .andExpect(jsonPath("$.errors[0].field").value("amount"))
                .andExpect(jsonPath("$.errors[0].message").value("Sai kiểu dữ liệu"));
    }

    @Test
    void malformedJsonIsRejectedWithoutParserDetails() throws Exception {
        String body = expectProblem(
                        mvc.perform(postJson(VALIDATED, "{\"name\":")), CommonErrorCode.MALFORMED_BODY, VALIDATED)
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).doesNotContain("tools.jackson").doesNotContain("Exception");
    }

    @Test
    void businessExceptionKeepsItsCodeAndDetail() throws Exception {
        expectProblem(mvc.perform(get(PROBE + "/business")), CommonErrorCode.NOT_FOUND, PROBE + "/business")
                .andExpect(jsonPath("$.detail").value("Không tìm thấy chứng từ mẫu SD-404"));
    }

    @Test
    void optimisticLockIsConflict() throws Exception {
        expectProblem(mvc.perform(get(PROBE + "/optimistic")), CommonErrorCode.CONFLICT, PROBE + "/optimistic")
                .andExpect(jsonPath("$.detail").value("Dữ liệu đã bị người khác sửa. Hãy tải lại rồi thử lại."));
    }

    @Test
    void lockTimeoutIsBusy() throws Exception {
        String body = expectProblem(
                        mvc.perform(get(PROBE + "/lock-timeout")), CommonErrorCode.BUSY, PROBE + "/lock-timeout")
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).doesNotContain("for update").doesNotContain("lock timeout");
    }

    @Test
    void integrityViolationHidesConstraintName() throws Exception {
        String body = expectProblem(
                        mvc.perform(get(PROBE + "/integrity")), CommonErrorCode.DATA_INTEGRITY, PROBE + "/integrity")
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).doesNotContain("sample_document_code_uq").doesNotContain("duplicate key");
    }

    /**
     * Thiếu quyền ném từ trong controller hay service không bị advice của MVC bắt mà đi tiếp tới chuỗi bảo mật, nên
     * cùng một chỗ ({@code ProblemAccessDeniedHandler}) tạo mọi thân 403 và header {@code WWW-Authenticate} của
     * resource server còn nguyên. Principal của {@code @WithMepUser} không phải token OAuth2 của Spring nên header chỉ
     * là {@code Bearer}, không có tham số {@code error}.
     */
    @Test
    void accessDeniedIsForbidden() throws Exception {
        expectProblem(mvc.perform(get(PROBE + "/denied")), CommonErrorCode.FORBIDDEN, PROBE + "/denied")
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, is("Bearer")))
                .andExpect(jsonPath("$.detail").value("Bạn không có quyền thực hiện thao tác này."));
    }

    /** Lỗi xác thực ném từ controller cũng đi tiếp tới entry point của chuỗi bảo mật: 401 kèm thử thách Bearer. */
    @Test
    void authenticationFailureInsideControllerIsUnauthorized() throws Exception {
        expectProblem(
                        mvc.perform(get(PROBE + "/unauthenticated")),
                        CommonErrorCode.UNAUTHENTICATED,
                        PROBE + "/unauthenticated")
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, startsWith("Bearer")))
                .andExpect(jsonPath("$.detail")
                        .value("Thiếu token, token không hợp lệ hoặc đã hết hạn. Hãy đăng nhập lại."));
    }

    /**
     * Lỗi không lường: thân không lộ thông điệp hay tên lớp của ngoại lệ, chỉ có {@code traceId}; dòng log {@code ERROR}
     * mang đúng {@code traceId} đó để bộ phận hỗ trợ tra được.
     */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void unexpectedErrorHidesDetailsButCarriesTraceId(CapturedOutput output) throws Exception {
        String body = expectProblem(
                        mvc.perform(get(PROBE + "/unexpected")), CommonErrorCode.INTERNAL, PROBE + "/unexpected")
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).doesNotContain("bí mật").doesNotContain("password").doesNotContain("IllegalStateException");
        String traceId = JsonPath.read(body, "$.traceId");
        assertThat(output.getOut() + output.getErr())
                .contains("ERROR")
                .contains(traceId)
                .contains("IllegalStateException");
    }

    /**
     * Client ngắt kết nối giữa chừng: không có ai nhận thân lỗi nên không ghi gì, không {@code ERROR}/{@code WARN} ở log của
     * request đó và không tính vào {@code mep.api.errors} (đó không phải lỗi của API); status là 500 (không phải 2xx) để
     * {@code IdempotencyFilter} không lưu gì. Kiểm theo {@code traceId} của chính request (context dùng chung, console còn
     * dòng của test khác). Một lỗi thật ngay sau đó vẫn {@code ERROR} kèm {@code traceId} và tăng bộ đếm.
     */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void clientDisconnectIsNotAnErrorAndWritesNoBody(CapturedOutput output) throws Exception {
        String abortTraceId = newTraceId();
        double before = errorCount();

        MockHttpServletResponse response = mvc.perform(
                        get(PROBE + "/client-abort").requestAttr(TraceIds.REQUEST_ATTRIBUTE, abortTraceId))
                .andReturn()
                .getResponse();

        assertThat(response.getContentAsByteArray()).isEmpty();
        assertThat(response.getStatus()).as("không được là 2xx").isEqualTo(500);
        assertThat(errorCount()).isEqualTo(before);
        assertThat(linesOf(output, abortTraceId))
                .allSatisfy(line ->
                        assertThat(line).doesNotContain("\"level\":\"ERROR\"").doesNotContain("\"level\":\"WARN\""));

        String errorTraceId = newTraceId();
        mvc.perform(get(PROBE + "/unexpected").requestAttr(TraceIds.REQUEST_ATTRIBUTE, errorTraceId))
                .andExpect(status().isInternalServerError());
        assertThat(errorCount()).isEqualTo(before + 1);
        assertThat(linesOf(output, errorTraceId))
                .anySatisfy(
                        line -> assertThat(line).contains("\"level\":\"ERROR\"").contains("IllegalStateException"));
    }

    /**
     * Cùng ngắt kết nối nhưng ở {@code POST} có {@code Idempotency-Key}: phản hồi không phải 2xx nên bộ lọc rollback và
     * <b>không lưu bản ghi phát lại</b> ({@code plt.idempotency_record}); gửi lại cùng khóa chạy lại từ đầu chứ không phát lại
     * một phản hồi rỗng.
     */
    @Test
    void clientDisconnectOnPostStoresNoIdempotencyRecord() throws Exception {
        String key = newIdempotencyKey();

        for (int attempt = 0; attempt < 2; attempt++) {
            MockHttpServletResponse response = mvc.perform(postJson(PROBE + "/client-abort", "{}", key))
                    .andReturn()
                    .getResponse();

            assertThat(response.getStatus()).isEqualTo(500);
            assertThat(response.getContentAsByteArray()).isEmpty();
            assertThat(response.getHeader("Idempotent-Replayed")).isNull();
            assertThat(storedRecord(key))
                    .as("bản ghi khóa sau lần gửi %d", attempt + 1)
                    .isEmpty();
        }
    }

    private Optional<IdempotencyRecord> storedRecord(String key) {
        return Objects.requireNonNull(
                asTenant(TENANT_A, () -> tx.execute(status -> records.findByUserIdAndIdempotencyKey(USER_A, key))));
    }

    /** Dòng console (JSON) của request mang {@code traceId}. */
    private static List<String> linesOf(CapturedOutput output, String traceId) {
        return (output.getOut() + output.getErr())
                .lines()
                .filter(line -> line.contains(traceId))
                .toList();
    }

    private static String newTraceId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private double errorCount() {
        return meters.find(ApiProblems.METRIC_ERRORS).counters().stream()
                .mapToDouble(counter -> counter.count())
                .sum();
    }

    @Test
    void typeMismatchOnQueryParameterIsInvalidParameter() throws Exception {
        expectProblem(
                        mvc.perform(get(PROBE + "/typed").param("count", "abc")),
                        CommonErrorCode.INVALID_PARAMETER,
                        PROBE + "/typed")
                .andExpect(jsonPath("$.errors[*].field", hasItem("count")));
    }

    @Test
    void missingRequiredParameterIsInvalidParameter() throws Exception {
        expectProblem(mvc.perform(get(PROBE + "/required")), CommonErrorCode.INVALID_PARAMETER, PROBE + "/required")
                .andExpect(jsonPath("$.errors[*].field", hasItem("q")));
    }

    /** Ràng buộc đặt thẳng trên tham số ({@code HandlerMethodValidationException}) cũng ra lỗi theo tên tham số. */
    @Test
    void constraintOnParameterIsValidationError() throws Exception {
        expectProblem(
                        mvc.perform(get(PROBE + "/bounded").param("size", "0")),
                        CommonErrorCode.VALIDATION,
                        PROBE + "/bounded")
                .andExpect(jsonPath("$.errors[0].field").value("size"))
                .andExpect(jsonPath("$.errors[0].message").value("phải lớn hơn hoặc bằng 1"));
    }

    @Test
    void unknownApiPathIsNotFound() throws Exception {
        expectProblem(mvc.perform(get("/api/khong-ton-tai")), CommonErrorCode.NOT_FOUND, "/api/khong-ton-tai");
    }

    /**
     * Thân lỗi luôn có đủ tám member của schema {@code ProblemDetail} trong {@code openapi.json} (client sinh từ tài liệu
     * khai cả tám là bắt buộc), kể cả {@code errors} là mảng rỗng khi không có lỗi theo field: một lỗi từ Spring MVC (404)
     * và một lỗi dựng ở chuỗi bảo mật (401, không qua controller).
     */
    @Test
    void problemBodiesCarryAllEightMembers() throws Exception {
        String notFound = mvc.perform(get("/api/khong-ton-tai"))
                .andExpect(status().isNotFound())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        String unauthenticated = mvc.perform(get("/api/me").with(SecurityMockMvcRequestPostProcessors.anonymous()))
                .andExpect(status().isUnauthorized())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);

        for (String body : List.of(notFound, unauthenticated)) {
            assertThat(JsonPath.<java.util.Map<String, Object>>read(body, "$").keySet())
                    .containsExactlyInAnyOrder(
                            "type", "title", "status", "detail", "instance", "code", "traceId", "errors");
            assertThat(JsonPath.<List<Object>>read(body, "$.errors")).isEmpty();
        }
    }

    @Test
    void unsupportedMethodIsMethodNotAllowed() throws Exception {
        expectProblem(mvc.perform(delete("/api/me")), CommonErrorCode.METHOD_NOT_ALLOWED, "/api/me")
                .andExpect(header().string(HttpHeaders.ALLOW, "GET"));
    }

    /**
     * Container chuyển lỗi của filter sang {@code /error} bằng một lần chuyển ERROR; MockMvc không tự làm nên test dựng
     * lại lần chuyển đó (như {@code SecurityWebIT.errorDispatchKeepsOriginalStatusButDirectAccessIsDenied}). Mã lấy
     * từ ngoại lệ chứ không từ status 500 mà container đặt, {@code traceId} là của request gốc, và {@code instance}
     * là đường dẫn gốc chứ không phải {@code /error}.
     */
    @Test
    void errorDispatchRendersProblemDetail() throws Exception {
        String originalTraceId = "0123456789abcdef0123456789abcdef";

        expectProblem(
                        mvc.perform(get("/error").with(request -> {
                            request.setDispatcherType(DispatcherType.ERROR);
                            request.setAttribute("jakarta.servlet.error.status_code", 500);
                            request.setAttribute(
                                    "jakarta.servlet.error.exception", new OptimisticLockingFailureException("bí mật"));
                            request.setAttribute("jakarta.servlet.error.request_uri", "/api/test/errors/from-filter");
                            request.setAttribute("vn.mep.traceId", originalTraceId);
                            return request;
                        })),
                        CommonErrorCode.CONFLICT,
                        "/api/test/errors/from-filter")
                .andExpect(jsonPath("$.traceId").value(originalTraceId));
    }

    /**
     * Mỗi thân lỗi dựng ra tăng {@code mep.api.errors{code,status}} đúng một lần, ở một điểm duy nhất ({@code ApiProblems}):
     * lỗi từ Spring MVC (404, 400) và cả lỗi dựng ở chuỗi bảo mật (401 không qua controller). Nhãn chỉ có mã và status,
     * không có đường dẫn, tenant hay người dùng.
     */
    @Test
    void everyProblemBodyIsCountedByCodeAndStatus() throws Exception {
        double notFound = errors(CommonErrorCode.NOT_FOUND);
        double validation = errors(CommonErrorCode.VALIDATION);
        double unauthenticated = errors(CommonErrorCode.UNAUTHENTICATED);

        mvc.perform(get(PROBE + "/business")).andExpect(status().isNotFound());
        mvc.perform(postJson(VALIDATED, "{\"name\":\" \",\"amount\":\"1\"}")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/me").with(SecurityMockMvcRequestPostProcessors.anonymous()))
                .andExpect(status().isUnauthorized());

        assertThat(errors(CommonErrorCode.NOT_FOUND)).isEqualTo(notFound + 1);
        assertThat(errors(CommonErrorCode.VALIDATION)).isEqualTo(validation + 1);
        assertThat(errors(CommonErrorCode.UNAUTHENTICATED)).isEqualTo(unauthenticated + 1);
        assertThat(meters.get("mep.api.errors")
                        .tag("code", "MEP-API-NOT-FOUND")
                        .counter()
                        .getId()
                        .getTags())
                .extracting(tag -> tag.getKey())
                // Hai nhãn tĩnh chung của mọi số liệu (management.metrics.tags, M6) cộng nhãn riêng của bộ đếm; không
                // bao giờ tenantId, userId.
                .containsExactlyInAnyOrder("code", "status", "application", "role");
    }

    private double errors(CommonErrorCode code) {
        var counter = meters.find("mep.api.errors")
                .tag("code", code.code())
                .tag("status", String.valueOf(code.httpStatus()))
                .counter();
        return counter == null ? 0.0 : counter.count();
    }

    /** Khẳng định chung cho mọi thân lỗi: status, kiểu nội dung và các member bắt buộc của ADR 0014. */
    private static ResultActions expectProblem(ResultActions result, CommonErrorCode code, String instance)
            throws Exception {
        return result.andExpect(status().is(code.httpStatus()))
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value(code.code()))
                .andExpect(jsonPath("$.type").value("urn:mep:problem:" + code.code()))
                .andExpect(jsonPath("$.title").value(code.title()))
                .andExpect(jsonPath("$.status").value(code.httpStatus()))
                .andExpect(jsonPath("$.instance").value(instance))
                .andExpect(jsonPath("$.traceId", matchesPattern("^[0-9a-f]{32}$")))
                .andExpect(jsonPath("$.errors").isArray());
    }
}
