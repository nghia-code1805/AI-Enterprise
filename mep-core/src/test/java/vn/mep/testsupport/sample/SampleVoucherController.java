package vn.mep.testsupport.sample;

import io.swagger.v3.oas.annotations.Hidden;
import java.math.BigDecimal;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.kernel.ETags;

/**
 * Endpoint mẫu của chứng từ mẫu để đi hết luồng khung chứng từ qua HTTP (cổng M5, {@code DocumentFlowGateIT}) theo quy ước
 * của ADR 0014: tạo, sửa số tiền ({@code PUT} + {@code If-Match}), gửi duyệt, duyệt ({@code POST} + {@code If-Match},
 * {@code Idempotency-Key} do bộ lọc kiểm), đọc kèm {@code ETag}, và {@code DELETE} chứng từ theo {@code If-Match}. Chứng từ
 * không còn là nháp thì trigger của database chặn xóa ({@code MEP01}) và {@code ApiProblems} đổi thành 409
 * {@code MEP-PLT-DOCUMENT-INVALID-STATE}. Chỉ chuyển lời gọi sang {@link SampleVoucherService} (quyền kiểm ở đó, không ở
 * controller).
 * <p>
 * Nạp trong cấu hình dùng chung của mọi test tích hợp ({@code MepTestDatabaseConfiguration}) để không tách context Spring, nên
 * gắn {@code @Hidden}: {@code OpenApiDocumentIT} dùng context mặc định và {@code docs/api/openapi.json} chỉ có API thật của lõi.
 */
@TestComponent
@RestController
@Profile("api")
@Hidden
@RequestMapping(SampleVoucherController.BASE_PATH)
public class SampleVoucherController {

    /** Đường dẫn gốc của tài nguyên chứng từ mẫu dùng khung chứng từ. */
    public static final String BASE_PATH = "/api/test/vouchers";

    private final SampleVoucherService service;

    public SampleVoucherController(SampleVoucherService service) {
        this.service = service;
    }

    /** Tạo chứng từ nháp: 201 kèm {@code Location} và {@code ETag} của phiên bản đầu. */
    @PostMapping
    public ResponseEntity<VoucherView> create(@RequestBody CreateRequest request) {
        SampleVoucher voucher = service.create(request.code(), request.amount());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + voucher.requireId()))
                .eTag(ETags.of(voucher))
                .body(view(voucher));
    }

    @GetMapping("/{id}")
    public ResponseEntity<VoucherView> get(@PathVariable("id") UUID id) {
        return withETag(service.get(id));
    }

    /** Đổi số tiền khi còn nháp, cần {@code If-Match} là {@code ETag} của lần đọc trước. */
    @PutMapping("/{id}/amount")
    public ResponseEntity<VoucherView> changeAmount(
            @PathVariable("id") UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @RequestBody AmountRequest request) {
        long expectedVersion = ETags.parseIfMatch(ifMatch);
        return withETag(service.changeAmount(id, expectedVersion, request.amount()));
    }

    /**
     * Gửi duyệt chứng từ nháp. Service {@code flush} nên {@code get} trong cùng transaction (transaction bao request của
     * {@code Idempotency-Key}) thấy {@code version} đã tăng và {@code ETag} là phiên bản vừa ghi.
     */
    @PostMapping("/{id}/submit")
    public ResponseEntity<VoucherView> submit(
            @PathVariable("id") UUID id, @RequestBody(required = false) @Nullable DecisionRequest request) {
        service.submit(id, request == null ? null : request.comment());
        return withETag(service.get(id));
    }

    /** Duyệt chứng từ đang chờ, cần {@code If-Match}; phản hồi mang số chứng từ và {@code ETag} mới. */
    @PostMapping("/{id}/approve")
    public ResponseEntity<VoucherView> approve(
            @PathVariable("id") UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @RequestBody(required = false) @Nullable DecisionRequest request) {
        long expectedVersion = ETags.parseIfMatch(ifMatch);
        return withETag(service.approve(id, expectedVersion, request == null ? null : request.comment()));
    }

    /** Trả chứng từ về nháp, cần {@code If-Match} và ý kiến (lý do) trong body. */
    @PostMapping("/{id}/return")
    public ResponseEntity<VoucherView> returnToDraft(
            @PathVariable("id") UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @RequestBody(required = false) @Nullable DecisionRequest request) {
        long expectedVersion = ETags.parseIfMatch(ifMatch);
        return withETag(service.returnVoucher(id, expectedVersion, request == null ? null : request.comment()));
    }

    /** Lịch sử sửa, trình, trả về và duyệt của chứng từ. */
    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable("id") UUID id) {
        return service.history(id);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable("id") UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    private static ResponseEntity<VoucherView> withETag(SampleVoucher voucher) {
        return ResponseEntity.ok().eTag(ETags.of(voucher)).body(view(voucher));
    }

    private static VoucherView view(SampleVoucher voucher) {
        return new VoucherView(
                voucher.requireId(),
                voucher.getCode(),
                voucher.getAmount(),
                voucher.getStatus().name(),
                voucher.getDocNo(),
                Objects.requireNonNull(voucher.getVersion(), "version"));
    }

    /** Body của {@code POST}: mã và số tiền (chuỗi hoặc số trong JSON). */
    public record CreateRequest(String code, BigDecimal amount) {}

    /** Body (tùy chọn) của trình, duyệt và trả về: ý kiến của người thao tác. */
    public record DecisionRequest(@Nullable String comment) {}

    /** Body của {@code PUT}: số tiền mới. */
    public record AmountRequest(BigDecimal amount) {}

    /** Chứng từ trả về: số tiền là chuỗi trong JSON, {@code docNo} chỉ có từ lúc duyệt. */
    public record VoucherView(
            UUID id,
            String code,
            BigDecimal amount,
            String status,
            @Nullable String docNo,
            long version) {}
}
