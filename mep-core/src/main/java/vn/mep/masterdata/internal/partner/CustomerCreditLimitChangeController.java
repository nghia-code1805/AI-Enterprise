package vn.mep.masterdata.internal.partner;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Đề nghị tăng hạn mức công nợ ({@code /api/customer-credit-limit-changes}, ADR 0050). Đề nghị tạo bằng
 * {@code PUT /api/customers/{id}/credit-limit} với số lớn hơn hạn mức hiện tại; ở đây xem, duyệt, từ chối, hủy. Quyền kiểm ở
 * {@link CustomerCreditLimitChangeService}; đổi trạng thái cần {@code If-Match}.
 */
@RestController
@Profile("api")
@RequestMapping("/api/customer-credit-limit-changes")
public class CustomerCreditLimitChangeController {

    private final CustomerCreditLimitChangeService service;

    CustomerCreditLimitChangeController(CustomerCreditLimitChangeService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<CustomerCreditLimitChangeView> listCustomerCreditLimitChanges(
            @SortableBy(
                            value = {"createdAt", "decidedAt"},
                            defaultSort = "createdAt,desc")
                    PageQuery pageQuery,
            @RequestParam(required = false) @Nullable CreditLimitChangeStatus status,
            @RequestParam(required = false) @Nullable UUID customerId) {
        return PageResult.of(service.page(status, customerId, pageQuery.toPageable()))
                .map(CustomerCreditLimitChangeController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<CustomerCreditLimitChangeView> getCustomerCreditLimitChange(@PathVariable UUID id) {
        return ok(service.get(id));
    }

    @PostMapping("/{id}/approve")
    public ResponseEntity<CustomerCreditLimitChangeView> approveCustomerCreditLimitChange(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable CustomerCreditLimitChangeDecisionRequest request) {
        return ok(service.approve(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.note()));
    }

    @PostMapping("/{id}/reject")
    public ResponseEntity<CustomerCreditLimitChangeView> rejectCustomerCreditLimitChange(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody CustomerCreditLimitChangeDecisionRequest request) {
        return ok(service.reject(id, ETags.parseIfMatch(ifMatch), request.note()));
    }

    @PostMapping("/{id}/cancel")
    public ResponseEntity<CustomerCreditLimitChangeView> cancelCustomerCreditLimitChange(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return ok(service.cancel(id, ETags.parseIfMatch(ifMatch)));
    }

    private static ResponseEntity<CustomerCreditLimitChangeView> ok(CustomerCreditLimitChange change) {
        return ResponseEntity.ok().eTag(ETags.of(change)).body(view(change));
    }

    private static CustomerCreditLimitChangeView view(CustomerCreditLimitChange change) {
        return new CustomerCreditLimitChangeView(
                change.requireId(),
                change.getCustomerId(),
                change.getPreviousLimit(),
                change.getRequestedLimit(),
                change.getReason(),
                change.getStatus(),
                change.getCreatedBy(),
                change.getCreatedAt(),
                change.getDecidedBy(),
                change.getDecidedAt(),
                change.getDecisionNote());
    }

    /** Ý kiến khi duyệt (tùy chọn, tối đa 500 ký tự) hoặc lý do từ chối (bắt buộc, 10–500 ký tự). */
    public record CustomerCreditLimitChangeDecisionRequest(
            @Nullable @Size(max = 500) String note) {}

    public record CustomerCreditLimitChangeView(
            UUID id,
            UUID customerId,
            BigDecimal previousLimit,
            BigDecimal requestedLimit,
            String reason,
            CreditLimitChangeStatus status,
            @Nullable UUID requestedBy,
            @Nullable Instant requestedAt,
            @Nullable UUID decidedBy,
            @Nullable Instant decidedAt,
            @Nullable String decisionNote) {}
}
