package vn.mep.testsupport.sample;

import java.math.BigDecimal;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.CursorPage;
import vn.mep.platform.kernel.CursorQuery;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Controller mẫu cho test cách ly và phân quyền: chỉ chuyển lời gọi sang {@link SampleDocumentService}, không kiểm
 * quyền và không nhận tenant từ request (không có tham số tenant nào). Body có thêm field khác, kể cả {@code tenantId},
 * thì bị từ chối 400 {@code MEP-API-MALFORMED-BODY} (ADR 0014). Nạp bằng {@code @Import}.
 */
@TestComponent
@RestController
@Profile("api")
@RequestMapping(SampleDocumentController.BASE_PATH)
public class SampleDocumentController {

    /** Đường dẫn gốc của tài nguyên chứng từ mẫu. */
    public static final String BASE_PATH = "/api/test/sample-documents";

    private final SampleDocumentService service;

    public SampleDocumentController(SampleDocumentService service) {
        this.service = service;
    }

    @GetMapping
    public List<SampleDocumentView> list() {
        return service.list().stream().map(SampleDocumentController::view).toList();
    }

    /** Phân trang offset: sort theo mã, số tiền hoặc ngày tạo (mặc định mã tăng dần), luôn thêm {@code id} cuối. */
    @GetMapping("/page")
    public PageResult<SampleDocumentView> page(
            @RequestParam(name = "codePrefix", defaultValue = "") String codePrefix,
            @SortableBy(
                            value = {"code", "amount", "createdAt"},
                            defaultSort = "code,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(codePrefix, pageQuery.toPageable())).map(SampleDocumentController::view);
    }

    /** Phân trang keyset theo {@code id} tăng dần. */
    @GetMapping("/feed")
    public CursorPage<SampleDocumentView> feed(
            @RequestParam(name = "codePrefix", defaultValue = "") String codePrefix, CursorQuery cursorQuery) {
        List<SampleDocumentView> rows =
                service.feed(codePrefix, cursorQuery.after(), cursorQuery.limitPlusOne()).stream()
                        .map(SampleDocumentController::view)
                        .toList();
        return CursorPage.of(rows, cursorQuery.size(), SampleDocumentView::id);
    }

    /**
     * Tạo chứng từ nháp: 201 kèm {@code Location} của chứng từ mới và {@code ETag} của phiên bản đầu ({@code "0"}, có
     * ngay khi lưu nên không cần flush), để test phát lại theo {@code Idempotency-Key} so được cả hai header.
     */
    @PostMapping
    public ResponseEntity<SampleDocumentView> create(@RequestBody CreateRequest request) {
        SampleDocument document = service.create(request.code());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + document.requireId()))
                .eTag(ETags.of(document))
                .body(view(document));
    }

    /** Một chứng từ, kèm {@code ETag} mạnh theo {@code version} để lần sửa sau gửi lại qua {@code If-Match}. */
    @GetMapping("/{id}")
    public ResponseEntity<SampleDocumentView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    /**
     * Đổi mã chứng từ, cần {@code If-Match} là {@code ETag} của lần đọc trước (ADR 0014). Header khai
     * {@code required = false} rồi tự {@link ETags#parseIfMatch}: thiếu header là 428, không phải 400 của Spring MVC.
     * Phản hồi mang {@code ETag} mới của phiên bản vừa ghi.
     */
    @PutMapping("/{id}")
    public ResponseEntity<SampleDocumentView> rename(
            @PathVariable UUID id,
            @RequestHeader(name = "If-Match", required = false) @Nullable String ifMatch,
            @RequestBody RenameRequest request) {
        long expectedVersion = ETags.parseIfMatch(ifMatch);
        return withETag(service.rename(id, expectedVersion, request.code()));
    }

    /**
     * Gửi duyệt chứng từ nháp, cần {@code If-Match} như {@code PUT}. Là {@code POST} nên đi qua bộ lọc
     * {@code Idempotency-Key}; phản hồi 200 mang {@code ETag} của phiên bản vừa ghi (service {@code saveAndFlush}).
     */
    @PostMapping("/{id}/submit")
    public ResponseEntity<SampleDocumentView> submit(
            @PathVariable UUID id, @RequestHeader(name = "If-Match", required = false) @Nullable String ifMatch) {
        long expectedVersion = ETags.parseIfMatch(ifMatch);
        return withETag(service.submit(id, expectedVersion));
    }

    private static ResponseEntity<SampleDocumentView> withETag(SampleDocument document) {
        return ResponseEntity.ok().eTag(ETags.of(document)).body(view(document));
    }

    private static SampleDocumentView view(SampleDocument document) {
        return new SampleDocumentView(
                document.requireId(),
                document.getTenantId(),
                document.getCode(),
                document.getAmount(),
                Objects.requireNonNull(document.getVersion(), "version"));
    }

    /** Body của {@code POST}: chỉ có mã chứng từ. */
    public record CreateRequest(String code) {}

    /** Body của {@code PUT}: mã mới của chứng từ. */
    public record RenameRequest(String code) {}

    /** Chứng từ trả về, kèm tenant mà hệ thống gán để test đối chiếu, số tiền (chuỗi trong JSON) và phiên bản. */
    public record SampleDocumentView(UUID id, UUID tenantId, String code, BigDecimal amount, long version) {}
}
