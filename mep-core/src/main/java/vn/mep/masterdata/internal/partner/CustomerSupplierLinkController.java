package vn.mep.masterdata.internal.partner;

import static vn.mep.masterdata.internal.partner.PartnerFields.blankToNull;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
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
 * Liên kết bù trừ khách hàng – nhà cung cấp ({@code /api/customer-supplier-links}, ADR 0028 mục "Cập nhật 2026-12-15"). Quyền kiểm
 * ở {@link CustomerSupplierLinkService}; duyệt, hủy, ngừng cần {@code If-Match}. {@code GET ?status=PENDING} là hàng chờ duyệt,
 * {@code GET /suggestions} là các cặp cùng mã số thuế chưa liên kết.
 */
@RestController
@Profile("api")
@RequestMapping("/api/customer-supplier-links")
public class CustomerSupplierLinkController {

    private final CustomerSupplierLinkService service;

    CustomerSupplierLinkController(CustomerSupplierLinkService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<CustomerSupplierLinkView> listCustomerSupplierLinks(
            @SortableBy(
                            value = {"createdAt", "effectiveFrom", "taxCode"},
                            defaultSort = "createdAt,desc")
                    PageQuery pageQuery,
            @RequestParam(required = false) @Nullable LinkStatus status,
            @RequestParam(required = false) @Nullable UUID customerId,
            @RequestParam(required = false) @Nullable UUID supplierId) {
        return PageResult.of(service.page(status, customerId, supplierId, pageQuery.toPageable()))
                .map(CustomerSupplierLinkController::view);
    }

    /**
     * Gợi ý liên kết. Thứ tự cố định (mã số thuế gốc, rồi mã khách hàng, mã nhà cung cấp, tăng dần): {@code sort} chỉ nhận
     * {@code taxCode} để giữ quy ước phân trang chung, hướng sắp bị bỏ qua.
     */
    @GetMapping("/suggestions")
    public PageResult<CustomerSupplierLinkSuggestionView> listCustomerSupplierLinkSuggestions(
            @SortableBy(
                            value = {"taxCode"},
                            defaultSort = "taxCode,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.suggestions(pageQuery.toPageable()))
                .map(s -> new CustomerSupplierLinkSuggestionView(
                        s.customerId(),
                        s.customerCode(),
                        s.customerName(),
                        s.supplierId(),
                        s.supplierCode(),
                        s.supplierName(),
                        s.taxCode()));
    }

    @GetMapping("/{id}")
    public ResponseEntity<CustomerSupplierLinkView> getCustomerSupplierLink(@PathVariable UUID id) {
        return ok(service.get(id));
    }

    @PostMapping
    public ResponseEntity<CustomerSupplierLinkView> createCustomerSupplierLink(
            @Valid @RequestBody CustomerSupplierLinkCreateRequest request) {
        CustomerSupplierLink link = service.create(
                request.customerId(), request.supplierId(), request.effectiveFrom(), blankToNull(request.note()));
        return ResponseEntity.created(URI.create("/api/customer-supplier-links/" + link.requireId()))
                .eTag(ETags.of(link))
                .body(view(link));
    }

    @PostMapping("/{id}/approve")
    public ResponseEntity<CustomerSupplierLinkView> approveCustomerSupplierLink(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return ok(service.approve(id, ETags.parseIfMatch(ifMatch)));
    }

    @PostMapping("/{id}/cancel")
    public ResponseEntity<CustomerSupplierLinkView> cancelCustomerSupplierLink(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return ok(service.cancel(id, ETags.parseIfMatch(ifMatch)));
    }

    @PostMapping("/{id}/deactivate")
    public ResponseEntity<CustomerSupplierLinkView> deactivateCustomerSupplierLink(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return ok(service.deactivate(id, ETags.parseIfMatch(ifMatch)));
    }

    private static ResponseEntity<CustomerSupplierLinkView> ok(CustomerSupplierLink link) {
        return ResponseEntity.ok().eTag(ETags.of(link)).body(view(link));
    }

    private static CustomerSupplierLinkView view(CustomerSupplierLink link) {
        return new CustomerSupplierLinkView(
                link.requireId(),
                link.getCustomerId(),
                link.getSupplierId(),
                link.getTaxCode(),
                link.getEffectiveFrom(),
                link.getNote(),
                link.getStatus(),
                link.getApprovedBy(),
                link.getApprovedAt(),
                link.getCreatedBy(),
                link.getUpdatedBy());
    }

    /** Đề nghị liên kết: khách hàng và nhà cung cấp đang dùng, cùng mã số thuế gốc; bù trừ được từ {@code effectiveFrom}. */
    public record CustomerSupplierLinkCreateRequest(
            @NotNull UUID customerId,
            @NotNull UUID supplierId,
            @NotNull LocalDate effectiveFrom,
            @Nullable @Size(max = 500) String note) {}

    public record CustomerSupplierLinkView(
            UUID id,
            UUID customerId,
            UUID supplierId,
            String taxCode,
            LocalDate effectiveFrom,
            @Nullable String note,
            LinkStatus status,
            @Nullable UUID approvedBy,
            @Nullable Instant approvedAt,
            @Nullable UUID createdBy,
            @Nullable UUID updatedBy) {}

    public record CustomerSupplierLinkSuggestionView(
            UUID customerId,
            String customerCode,
            String customerName,
            UUID supplierId,
            String supplierCode,
            String supplierName,
            String taxCode) {}
}
