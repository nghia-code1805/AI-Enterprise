package vn.mep.platform.internal.web.idempotency;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import org.springframework.util.LinkedCaseInsensitiveMap;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;
import vn.mep.platform.internal.web.ApiProblems;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Bộ lọc {@code Idempotency-Key} của {@code POST} (ADR 0014): cùng một khóa gửi hai lần thì chỉ ghi một lần, lần sau
 * nhận lại đúng phản hồi 2xx đã lưu (status, {@code Content-Type}, {@code Location}, {@code ETag}, body) kèm header
 * {@code Idempotent-Replayed: true}.
 * <p>
 * <b>Phạm vi.</b> Chỉ {@code POST} dưới {@code /api/**} của người dùng ({@link CurrentUser}); đường dẫn khớp như quy
 * tắc {@code /api/**} của chuỗi bảo mật (đã giải mã, bỏ context path), nên không lách được bằng cách mã hóa đường dẫn.
 * Client dịch vụ đi qua mà không cần khóa: token của nó không có tenant, nên không ghi được bảng có RLS, kể cả
 * {@code plt.idempotency_record} (lệch spec số 3 của ADR 0014; xem lại khi chốt "gateway gọi lõi thay mặt một tenant").
 * Request chưa xác thực cũng đi qua để chuỗi bảo mật trả 401 như mọi nơi. {@code PUT}/{@code PATCH}/{@code DELETE}
 * không cần khóa vì đã có {@code If-Match}.
 * <p>
 * <b>Một transaction bao cả request, nên ghi đúng một lần.</b> Bộ lọc đứng ngay sau {@code TenantContextFilter} trong
 * chuỗi bảo mật, nên transaction nó mở đã mang tenant của người dùng. Trong transaction đó nó lấy advisory lock theo
 * {@code (tenant, người dùng, khóa)}, tra bản ghi, chạy controller (service {@code @Transactional} tham gia cùng
 * transaction), lưu phản hồi 2xx rồi commit chung với dữ liệu nghiệp vụ: dữ liệu và bản ghi khóa cùng được ghi hoặc
 * cùng mất, không có lúc "đã ghi dữ liệu mà chưa ghi khóa" để lần gửi lại chạy thêm một lần. Phản hồi được đệm bằng
 * {@link ContentCachingResponseWrapper} và chỉ gửi cho client sau khi commit xong, nên client không bao giờ nhận 2xx
 * cho dữ liệu cuối cùng không được ghi. Tenant của khóa lấy từ {@link CurrentUser}, cùng danh tính mà
 * {@code TenantContextFilter} đã dùng, không bao giờ từ request.
 * <p>
 * <b>Advisory lock để bản trùng chờ rồi được phát lại.</b> Hai request cùng khóa chạy đồng thời thì request sau chờ ở
 * lock tới khi request trước commit hoặc rollback, rồi tra thấy bản ghi vừa commit và phát lại; chờ quá
 * {@code lock_timeout} thì 409 {@code MEP-API-IDEMPOTENCY-IN-PROGRESS}. "Khóa rồi tra" chỉ đúng ở mức cô lập mặc định
 * READ COMMITTED của PostgreSQL: mỗi câu lệnh thấy mọi thứ đã commit trước khi câu đó bắt đầu, nên câu tra chạy sau khi
 * lấy được lock thấy bản ghi của request trước. Ở REPEATABLE READ (hay SERIALIZABLE), snapshot lấy ở câu lệnh đầu tiên
 * của transaction (câu đặt biến phiên), trước lúc chờ lock, nên request sau không thấy bản ghi, chạy lại controller rồi
 * vấp chỉ mục duy nhất. Vì vậy transaction này luôn mở với isolation mặc định, không được nâng mức cô lập.
 * <p>
 * <b>Quy tắc {@code saveAndFlush}.</b> Commit nằm ở đây, sau khi controller đã dựng phản hồi. Service của {@code POST}
 * muốn trả {@code version} mới ({@code ETag}) phải {@code saveAndFlush} trước khi trả về, nếu không {@code version}
 * chỉ tăng lúc commit và phản hồi mang phiên bản cũ. Lỗi lộ ra ở lần flush cuối request (khi lưu khóa, vì
 * {@code IdempotencyStore#save} flush cả persistence context) hay lúc commit (khóa lạc quan, ràng buộc database) vẫn
 * kịp đổi phản hồi: phản hồi đã đệm bị bỏ và client nhận thân lỗi theo bảng của {@link ApiProblems} (ví dụ 409).
 * <p>
 * <b>Bỏ phản hồi đã đệm</b> (status 2xx mà transaction đã bị đánh dấu rollback-only, lưu khóa hay commit lỗi, chain ném
 * lỗi): trước khi gọi chain, bộ lọc chụp các header đã có trên phản hồi (CORS và header của các filter trước). Khi phải
 * bỏ, nó xóa body đã đệm, {@code reset()} phản hồi gốc (chưa gửi gì vì body còn trong bộ đệm) rồi đặt lại các header
 * đã chụp: {@code Location}/{@code ETag} của lần ghi hỏng không lọt ra, còn header CORS vẫn có để trình duyệt đọc được
 * thân lỗi.
 * <p>
 * Các bước, đúng thứ tự:
 * <ol>
 *   <li>không phải {@code POST} dưới {@code /api/**}, không có {@link CurrentUser}, hoặc đúng đường tải tệp nhập danh mục
 *       {@code POST /api/import-batches} (ngoại lệ duy nhất, ADR 0030): đi tiếp, không làm gì;</li>
 *   <li>đọc {@code Idempotency-Key}, bỏ cặp nháy kép bao ngoài nếu có; thiếu, lặp header hoặc sai dạng (1–128 ký tự
 *       {@code [A-Za-z0-9._:-]}) thì 400 {@code MEP-API-IDEMPOTENCY-KEY-INVALID};</li>
 *   <li>{@code Content-Length} vượt {@code mep.web.idempotency.max-request-size} thì 413 mà không đọc body; nếu không,
 *       đọc tối đa giới hạn + 1 byte, vượt thì cũng 413; chain nhận body đã đọc qua {@link CachedBodyRequest};</li>
 *   <li>dấu vân tay: SHA-256 hex của {@code METHOD + " " + requestURI + ("?" + query) + "\n"} nối với body;</li>
 *   <li>trong transaction: khóa; tra bản ghi (quá hạn theo bean {@link Clock} thì xóa và coi như chưa có; khác dấu vân
 *       tay thì 422 {@code MEP-API-IDEMPOTENCY-KEY-REUSED}; trùng thì phát lại); chạy chain; 2xx thì lưu phản hồi rồi
 *       commit, không phải 2xx thì rollback (không lưu, client được thử lại cùng khóa);</li>
 *   <li>commit xong mới gửi body đã đệm cho client.</li>
 * </ol>
 * Lỗi của chính bộ lọc được ghi bằng {@link ApiProblems#write}, không ném ra (ngoại lệ thoát khỏi filter thành 500 ở
 * {@code /error}): khóa sai dạng, body quá lớn, không mở được transaction (PostgreSQL dừng, pool cạn quá
 * {@code connection-timeout}: 503 {@code BUSY}), lỗi khóa, lưu hay commit. Hai trường hợp bay ra ngoài bộ lọc: ngoại lệ
 * từ chain thì rollback rồi ném lại nguyên vẹn để container xử lý như mọi lỗi; và {@code IOException} khi đọc body (client
 * ngắt kết nối, chunk hỏng) bay ra trước khi mở transaction, vì không còn client để nhận thân lỗi.
 * <p>
 * Lỗi ném từ {@code afterCommit} của một {@code TransactionSynchronization} (do service đăng ký) xảy ra <b>sau</b> khi
 * đã commit: dữ liệu và bản ghi khóa đã ghi, nhưng bộ lọc vẫn coi lệnh commit là lỗi nên client có thể nhận thân lỗi.
 * Client gửi lại cùng khóa thì nhận phát lại phản hồi 2xx đã lưu, không chạy lại controller.
 * <p>
 * Không tự đăng ký vào servlet container: {@code IdempotencyConfiguration} khai bean kèm {@code FilterRegistrationBean}
 * tắt, và {@code SecurityConfiguration} gắn bộ lọc vào chuỗi bảo mật sau {@code TenantContextFilter}.
 */
public final class IdempotencyFilter extends OncePerRequestFilter {

    /** Header mang khóa chống gửi trùng của mỗi {@code POST}. */
    public static final String KEY_HEADER = "Idempotency-Key";

    /** Header đánh dấu phản hồi là bản phát lại của lần gửi trước, không phải kết quả của lần chạy này. */
    public static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private static final Logger log = LoggerFactory.getLogger(IdempotencyFilter.class);

    /** Request cần khóa: khớp như quy tắc {@code /api/**} của chuỗi bảo mật (đường dẫn đã giải mã, bỏ context path). */
    private static final RequestMatcher REQUIRES_KEY =
            PathPatternRequestMatcher.pathPattern(HttpMethod.POST, "/api/**");

    /**
     * Ngoại lệ có chủ ý (ADR 0030): tải tệp nhập danh mục lên là thân thô tới 10 MiB, lớn hơn giới hạn đọc vào bộ nhớ của bộ lọc này;
     * chống gửi trùng ở đó do mã băm nội dung tệp (`MEP-PLT-IMPORT-DUPLICATE-FILE`). Chỉ đúng đường dẫn này, không phải đường con.
     */
    private static final RequestMatcher EXEMPT_UPLOAD =
            PathPatternRequestMatcher.pathPattern(HttpMethod.POST, "/api/import-batches");

    private static final Pattern KEY_FORMAT = Pattern.compile("[A-Za-z0-9._:-]{1,128}");

    /**
     * REQUIRED với isolation mặc định (READ COMMITTED của PostgreSQL): "khóa rồi tra" cần mỗi câu lệnh thấy dữ liệu đã
     * commit trước nó (xem Javadoc của lớp). Không đặt mức cô lập cao hơn.
     */
    private static final TransactionDefinition REQUEST_TRANSACTION = requestTransaction();

    private final IdempotencyStore store;
    private final PlatformTransactionManager transactionManager;
    private final ApiProblems problems;
    private final Duration ttl;
    private final long maxRequestBytes;
    private final Clock clock;

    IdempotencyFilter(
            IdempotencyStore store,
            PlatformTransactionManager transactionManager,
            ApiProblems problems,
            IdempotencyProperties properties,
            Clock clock) {
        this.store = store;
        this.transactionManager = transactionManager;
        this.problems = problems;
        this.ttl = properties.ttl();
        this.maxRequestBytes = properties.maxRequestSize().toBytes();
        this.clock = clock;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Optional<CurrentUser> user = REQUIRES_KEY.matches(request) && !EXEMPT_UPLOAD.matches(request)
                ? CurrentUser.current()
                : Optional.empty();
        if (user.isEmpty()) {
            chain.doFilter(request, response);
            return;
        }

        List<String> keyHeaders = Collections.list(request.getHeaders(KEY_HEADER));
        if (keyHeaders.size() != 1) {
            rejectKey(
                    request,
                    response,
                    keyHeaders.isEmpty()
                            ? "Thiếu header Idempotency-Key: mỗi lần gửi POST cần một khóa mới (ví dụ một UUID), gửi lại"
                                    + " thì dùng đúng khóa cũ."
                            : "Chỉ gửi một header Idempotency-Key cho mỗi yêu cầu.");
            return;
        }
        String key = unquote(keyHeaders.get(0));
        if (!KEY_FORMAT.matcher(key).matches()) {
            rejectKey(
                    request,
                    response,
                    "Idempotency-Key phải gồm 1–128 ký tự chữ, số, dấu chấm, gạch dưới, hai chấm hoặc gạch ngang.");
            return;
        }

        if (request.getContentLengthLong() > maxRequestBytes) {
            rejectTooLarge(request, response);
            return;
        }
        byte[] body = request.getInputStream().readNBytes((int) (maxRequestBytes + 1));
        if (body.length > maxRequestBytes) {
            rejectTooLarge(request, response);
            return;
        }

        String requestPath = pathWithQuery(request);
        String fingerprint = fingerprint(request.getMethod(), requestPath, body);
        TransactionStatus transaction;
        try {
            transaction = transactionManager.getTransaction(REQUEST_TRANSACTION);
        } catch (RuntimeException failure) {
            problems.write(response, problems.fromException(failure, request));
            return;
        }
        try {
            processInTransaction(
                    new CachedBodyRequest(request, body),
                    response,
                    chain,
                    transaction,
                    new Attempt(user.get(), key, requestPath, fingerprint));
        } finally {
            // Lưới an toàn (ví dụ Error giữa chừng): không để transaction và kết nối treo lại trên luồng của container.
            if (!transaction.isCompleted()) {
                rollback(transaction);
            }
        }
    }

    /** Bước 5–7: khóa, tra, chạy chain, lưu và commit (hoặc rollback), rồi mới gửi body cho client. */
    private void processInTransaction(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain chain,
            TransactionStatus transaction,
            Attempt attempt)
            throws IOException, ServletException {
        CurrentUser user = attempt.user();
        Optional<IdempotencyRecord> existing;
        try {
            store.lock(user.tenantId(), user.userId(), attempt.key());
            existing = store.find(user.userId(), attempt.key());
            if (existing.isPresent() && !existing.get().getExpiresAt().isAfter(clock.instant())) {
                store.delete(existing.get());
                existing = Optional.empty();
            }
        } catch (PessimisticLockingFailureException timeout) {
            // Sau 55P03 transaction của PostgreSQL đã hỏng: chỉ còn rollback, không dùng tiếp.
            rollback(transaction);
            log.info("Yêu cầu cùng Idempotency-Key vẫn đang chạy, chờ khóa quá lock_timeout: {}", timeout.toString());
            problems.write(response, problems.withDefaultDetail(CommonErrorCode.IDEMPOTENCY_IN_PROGRESS, request));
            return;
        } catch (RuntimeException failure) {
            rollback(transaction);
            problems.write(response, problems.fromException(failure, request));
            return;
        }

        if (existing.isPresent()) {
            rollback(transaction);
            IdempotencyRecord record = existing.get();
            if (record.getRequestHash().equals(attempt.fingerprint())) {
                replay(record, response);
            } else {
                problems.write(response, problems.withDefaultDetail(CommonErrorCode.IDEMPOTENCY_KEY_REUSED, request));
            }
            return;
        }

        HeaderSnapshot headersBeforeChain = HeaderSnapshot.of(response);
        ContentCachingResponseWrapper buffered = new ContentCachingResponseWrapper(response);
        try {
            chain.doFilter(request, buffered);
        } catch (IOException | ServletException | RuntimeException | Error failure) {
            rollback(transaction);
            discard(buffered, response, headersBeforeChain);
            throw failure;
        }

        int status = buffered.getStatus();
        if (status < 200 || status > 299) {
            // Không lưu phản hồi lỗi: lần gửi lại cùng khóa chạy lại từ đầu.
            rollback(transaction);
            buffered.copyBodyToResponse();
            return;
        }
        if (transaction.isRollbackOnly()) {
            rollback(transaction);
            discard(buffered, response, headersBeforeChain);
            IllegalStateException misleadingSuccess = new IllegalStateException("Phản hồi " + status
                    + " nhưng transaction của request đã bị đánh dấu rollback-only (thường do controller bắt lỗi của"
                    + " service rồi vẫn trả 2xx): dữ liệu không được ghi");
            problems.write(response, problems.fromException(misleadingSuccess, request));
            return;
        }
        try {
            store.save(new IdempotencyRecord(
                    user.userId(),
                    attempt.key(),
                    attempt.fingerprint(),
                    request.getMethod(),
                    attempt.requestPath(),
                    status,
                    buffered.getContentType(),
                    buffered.getHeader(HttpHeaders.LOCATION),
                    buffered.getHeader(HttpHeaders.ETAG),
                    buffered.getContentAsByteArray(),
                    clock.instant().plus(ttl)));
            transactionManager.commit(transaction);
        } catch (RuntimeException failure) {
            // Lỗi lúc flush khi lưu khóa hoặc lúc commit (khóa lạc quan, ràng buộc database): dữ liệu không được ghi.
            if (!transaction.isCompleted()) {
                rollback(transaction);
            }
            discard(buffered, response, headersBeforeChain);
            problems.write(response, problems.fromException(failure, request));
            return;
        }
        buffered.copyBodyToResponse();
    }

    private void rollback(TransactionStatus transaction) {
        try {
            transactionManager.rollback(transaction);
        } catch (RuntimeException failure) {
            // Thường do mất kết nối: kết nối bị bỏ nên dữ liệu chưa commit cũng không còn; phản hồi đi tiếp như dự
            // định.
            log.error("Rollback transaction của bộ lọc Idempotency-Key thất bại", failure);
        }
    }

    private void rejectKey(HttpServletRequest request, HttpServletResponse response, String detail) throws IOException {
        problems.write(
                response,
                problems.of(
                        CommonErrorCode.IDEMPOTENCY_KEY_INVALID,
                        detail,
                        List.of(new FieldViolation(
                                KEY_HEADER, "Bắt buộc có đúng một khóa, 1–128 ký tự [A-Za-z0-9._:-]")),
                        request));
    }

    private void rejectTooLarge(HttpServletRequest request, HttpServletResponse response) throws IOException {
        problems.write(
                response,
                problems.of(
                        CommonErrorCode.PAYLOAD_TOO_LARGE,
                        "Nội dung gửi lên vượt quá giới hạn " + maxRequestBytes + " byte.",
                        List.of(),
                        request));
    }

    /** Phát lại phản hồi đã lưu, kèm {@value #REPLAYED_HEADER}{@code : true}. */
    private static void replay(IdempotencyRecord record, HttpServletResponse response) throws IOException {
        byte[] body = record.getResponseBody();
        response.setStatus(record.getResponseStatus());
        String contentType = record.getResponseContentType();
        if (contentType != null) {
            response.setContentType(contentType);
        }
        String location = record.getResponseLocation();
        if (location != null) {
            response.setHeader(HttpHeaders.LOCATION, location);
        }
        String etag = record.getResponseEtag();
        if (etag != null) {
            response.setHeader(HttpHeaders.ETAG, etag);
        }
        response.setHeader(REPLAYED_HEADER, "true");
        response.setContentLength(body.length);
        response.getOutputStream().write(body);
    }

    /**
     * Bỏ phản hồi của lần chạy hỏng: xóa body đã đệm, {@code reset()} phản hồi gốc rồi đặt lại header đã có trước chain.
     * Phản hồi gốc đã gửi đi (chain gọi {@code sendError}/{@code sendRedirect}) thì không còn đổi được.
     */
    private static void discard(
            ContentCachingResponseWrapper buffered, HttpServletResponse response, HeaderSnapshot headersBeforeChain) {
        buffered.resetBuffer();
        if (response.isCommitted()) {
            return;
        }
        response.reset();
        headersBeforeChain.restore(response);
    }

    private static String unquote(String value) {
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            return value.substring(1, value.length() - 1);
        }
        return value;
    }

    /** {@code requestURI} (chưa giải mã) kèm {@code "?" + query} khi có query. */
    private static String pathWithQuery(HttpServletRequest request) {
        String query = request.getQueryString();
        return query == null || query.isEmpty() ? request.getRequestURI() : request.getRequestURI() + "?" + query;
    }

    /** SHA-256 hex của {@code METHOD + " " + đường dẫn kèm query + "\n"} nối với body (ADR 0014). */
    static String fingerprint(String method, String requestPath, byte[] body) {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("JVM thiếu SHA-256, thuật toán bắt buộc của mọi bản Java", missing);
        }
        digest.update((method + " " + requestPath + "\n").getBytes(StandardCharsets.UTF_8));
        digest.update(body);
        return HexFormat.of().formatHex(digest.digest());
    }

    private static TransactionDefinition requestTransaction() {
        DefaultTransactionDefinition definition =
                new DefaultTransactionDefinition(TransactionDefinition.PROPAGATION_REQUIRED);
        definition.setName(IdempotencyFilter.class.getName());
        return definition;
    }

    /** Lần chạy của một request: người dùng, khóa, đường dẫn kèm query và dấu vân tay. */
    private record Attempt(CurrentUser user, String key, String requestPath, String fingerprint) {}

    /** Header đã có trên phản hồi trước khi gọi chain, trừ {@code Content-Type}/{@code Content-Length} của thân lỗi. */
    private record HeaderSnapshot(Map<String, List<String>> headers) {

        static HeaderSnapshot of(HttpServletResponse response) {
            Map<String, List<String>> headers = new LinkedCaseInsensitiveMap<>();
            for (String name : response.getHeaderNames()) {
                if (!HttpHeaders.CONTENT_TYPE.equalsIgnoreCase(name)
                        && !HttpHeaders.CONTENT_LENGTH.equalsIgnoreCase(name)) {
                    headers.putIfAbsent(name, List.copyOf(response.getHeaders(name)));
                }
            }
            return new HeaderSnapshot(headers);
        }

        void restore(HttpServletResponse response) {
            headers.forEach((name, values) -> values.forEach(value -> response.addHeader(name, value)));
        }
    }
}
