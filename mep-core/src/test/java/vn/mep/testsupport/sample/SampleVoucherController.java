package vn.mep.testsupport.sample;

import io.swagger.v3.oas.annotations.Hidden;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.ETags;

/**
 * Endpoint mẫu để kiểm đầu–cuối lỗi của khung chứng từ qua HTTP: {@code DELETE} chứng từ mẫu theo quy ước {@code If-Match}
 * (ADR 0014); chứng từ không còn là nháp thì trigger của database chặn ({@code MEP01}) và {@code ApiProblems} đổi thành 409
 * {@code MEP-PLT-DOCUMENT-INVALID-STATE}. Chỉ chuyển lời gọi sang {@link SampleVoucherService}.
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
    public static final String BASE_PATH = "/api/test/sample-vouchers";

    private final SampleVoucherService service;

    public SampleVoucherController(SampleVoucherService service) {
        this.service = service;
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable("id") UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }
}
