package vn.mep.platform.internal.legalparam;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.LegalParamValue.Unit;
import vn.mep.platform.internal.legalparam.LegalParamService.NewLegalParam;

/**
 * Cổng của bên vận hành SaaS để thêm tham số pháp lý ({@code /api/operator/legal-params}, ADR 0027). Chỉ client dịch vụ có quyền
 * {@code operator.legal-param:create} dùng được (kiểm ở {@link LegalParamService}); người dùng của tenant nhận 403. Client dịch vụ
 * không cần {@code Idempotency-Key} (ADR 0014): gửi lại thì thêm một dòng giống hệt dòng trước, không đổi kết quả tra (dòng ghi
 * sau thắng và cùng giá trị).
 */
@RestController
@Profile("api")
@RequestMapping("/api/operator/legal-params")
public class LegalParamOperatorController {

    private final LegalParamService service;

    LegalParamOperatorController(LegalParamService service) {
        this.service = service;
    }

    /** Thêm một dòng tham số pháp lý. */
    @PostMapping
    public ResponseEntity<AddedLegalParam> addLegalParam(@Valid @RequestBody AddLegalParamRequest request) {
        UUID id = service.add(new NewLegalParam(
                request.key(),
                request.region(),
                request.value(),
                request.unit(),
                request.effectiveFrom(),
                request.effectiveTo(),
                request.sourceDoc()));
        return ResponseEntity.status(201).body(new AddedLegalParam(id));
    }

    /** Body thêm tham số; {@code effectiveTo} chỉ khi luật hết hiệu lực mà không có mức thay thế. */
    public record AddLegalParamRequest(
            @NotBlank @Size(max = 100) @Pattern(regexp = "^[a-z][a-z0-9_]*(\\.[a-z0-9_]+)*$")
            String key,

            @Nullable @Size(max = 8) @Pattern(regexp = "^[A-Z0-9-]{1,8}$")
            String region,

            @NotNull BigDecimal value,

            @NotNull Unit unit,

            @NotNull LocalDate effectiveFrom,

            @Nullable LocalDate effectiveTo,

            @NotBlank @Size(max = 1000) String sourceDoc) {}

    /** Kết quả thêm. */
    public record AddedLegalParam(UUID id) {}
}
