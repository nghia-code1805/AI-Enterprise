package vn.mep.testsupport.sample;

import java.util.List;
import java.util.UUID;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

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

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SampleDocumentView create(@RequestBody CreateRequest request) {
        return view(service.create(request.code()));
    }

    private static SampleDocumentView view(SampleDocument document) {
        return new SampleDocumentView(document.requireId(), document.getTenantId(), document.getCode());
    }

    /** Body của {@code POST}: chỉ có mã chứng từ. */
    public record CreateRequest(String code) {}

    /** Chứng từ trả về, kèm tenant mà hệ thống gán để test đối chiếu. */
    public record SampleDocumentView(UUID id, UUID tenantId, String code) {}
}
