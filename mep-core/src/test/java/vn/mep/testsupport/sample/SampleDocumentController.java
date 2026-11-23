package vn.mep.testsupport.sample;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.CursorPage;
import vn.mep.platform.kernel.CursorQuery;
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
@RequestMapping("/api/test/sample-documents")
public class SampleDocumentController {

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

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SampleDocumentView create(@RequestBody CreateRequest request) {
        return view(service.create(request.code()));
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

    /** Chứng từ trả về, kèm tenant mà hệ thống gán để test đối chiếu, số tiền (chuỗi trong JSON) và phiên bản. */
    public record SampleDocumentView(UUID id, UUID tenantId, String code, BigDecimal amount, long version) {}
}
