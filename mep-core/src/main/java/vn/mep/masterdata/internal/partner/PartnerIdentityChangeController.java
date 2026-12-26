package vn.mep.masterdata.internal.partner;

import static vn.mep.masterdata.internal.partner.PartnerFields.TAX_CODE_MESSAGE;
import static vn.mep.masterdata.internal.partner.PartnerFields.TAX_CODE_PATTERN;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Đề nghị sửa tên, mã số thuế của khách hàng, nhà cung cấp đã duyệt (ADR 0069). Quyền kiểm ở {@link PartnerIdentityChangeService}; duyệt cần
 * đăng nhập hai lớp; đổi trạng thái cần {@code If-Match}.
 */
@RestController
@Profile("api")
public class PartnerIdentityChangeController {

    static final String BASE_PATH = "/api/partner-identity-changes";

    private final PartnerIdentityChangeService service;

    PartnerIdentityChangeController(PartnerIdentityChangeService service) {
        this.service = service;
    }

    @PostMapping("/api/customers/{id}/identity-changes")
    public ResponseEntity<PartnerIdentityChangeView> requestCustomerIdentityChange(
            @PathVariable UUID id, @Valid @RequestBody PartnerIdentityChangeRequest request) {
        return created(PartnerKind.CUSTOMER, id, request);
    }

    @PostMapping("/api/suppliers/{id}/identity-changes")
    public ResponseEntity<PartnerIdentityChangeView> requestSupplierIdentityChange(
            @PathVariable UUID id, @Valid @RequestBody PartnerIdentityChangeRequest request) {
        return created(PartnerKind.SUPPLIER, id, request);
    }

    /** {@code partnerId} là id khách hàng hoặc nhà cung cấp. */
    @GetMapping(BASE_PATH)
    public PageResult<PartnerIdentityChangeView> listPartnerIdentityChanges(
            @SortableBy(
                            value = {"createdAt", "decidedAt"},
                            defaultSort = "createdAt,desc")
                    PageQuery pageQuery,
            @RequestParam(required = false) @Nullable IdentityChangeStatus status,
            @RequestParam(required = false) @Nullable UUID partnerId) {
        return PageResult.of(service.page(status, partnerId, pageQuery.toPageable()))
                .map(PartnerIdentityChangeController::view);
    }

    @GetMapping(BASE_PATH + "/{id}")
    public ResponseEntity<PartnerIdentityChangeView> getPartnerIdentityChange(@PathVariable UUID id) {
        return ok(service.get(id));
    }

    @PostMapping(BASE_PATH + "/{id}/approve")
    public ResponseEntity<PartnerIdentityChangeView> approvePartnerIdentityChange(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable PartnerIdentityChangeDecisionRequest request) {
        return ok(service.approve(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.note()));
    }

    @PostMapping(BASE_PATH + "/{id}/reject")
    public ResponseEntity<PartnerIdentityChangeView> rejectPartnerIdentityChange(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody PartnerIdentityChangeDecisionRequest request) {
        return ok(service.reject(id, ETags.parseIfMatch(ifMatch), request.note()));
    }

    @PostMapping(BASE_PATH + "/{id}/cancel")
    public ResponseEntity<PartnerIdentityChangeView> cancelPartnerIdentityChange(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return ok(service.cancel(id, ETags.parseIfMatch(ifMatch)));
    }

    private ResponseEntity<PartnerIdentityChangeView> created(
            PartnerKind kind, UUID partnerId, PartnerIdentityChangeRequest request) {
        PartnerIdentityChange change = service.create(
                kind,
                partnerId,
                request.name().strip(),
                PartnerFields.blankToNull(request.taxCode()),
                request.reason());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + change.requireId()))
                .eTag(ETags.of(change))
                .body(view(change));
    }

    private static ResponseEntity<PartnerIdentityChangeView> ok(PartnerIdentityChange change) {
        return ResponseEntity.ok().eTag(ETags.of(change)).body(view(change));
    }

    private static PartnerIdentityChangeView view(PartnerIdentityChange change) {
        return new PartnerIdentityChangeView(
                change.requireId(),
                change.getPartnerKind(),
                change.getPartnerId(),
                change.getPreviousName(),
                change.getPreviousTaxCode(),
                change.getRequestedName(),
                change.getRequestedTaxCode(),
                change.getReason(),
                change.getStatus(),
                change.getCreatedBy(),
                change.getCreatedAt(),
                change.getDecidedBy(),
                change.getDecidedAt(),
                change.getDecisionNote());
    }

    /** Tên và mã số thuế mới, gửi đủ cả hai; mã số thuế trống là không có. Lý do dài 10–500 ký tự. */
    public record PartnerIdentityChangeRequest(
            @NotBlank @Size(max = 200) String name,

            @Nullable @Pattern(regexp = TAX_CODE_PATTERN, message = TAX_CODE_MESSAGE)
            String taxCode,

            @NotBlank @Size(max = 500) String reason) {}

    /** Ý kiến khi duyệt (tùy chọn, tối đa 500 ký tự) hoặc lý do từ chối (bắt buộc, 10–500 ký tự). */
    public record PartnerIdentityChangeDecisionRequest(
            @Nullable @Size(max = 500) String note) {}

    public record PartnerIdentityChangeView(
            UUID id,
            PartnerKind partnerKind,
            UUID partnerId,
            String previousName,
            @Nullable String previousTaxCode,
            String requestedName,
            @Nullable String requestedTaxCode,
            String reason,
            IdentityChangeStatus status,
            @Nullable UUID requestedBy,
            @Nullable Instant requestedAt,
            @Nullable UUID decidedBy,
            @Nullable Instant decidedAt,
            @Nullable String decisionNote) {}
}
