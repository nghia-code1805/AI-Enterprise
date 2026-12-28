package vn.mep.masterdata.internal.partner;

import static vn.mep.masterdata.internal.partner.PartnerFields.CODE_PATTERN;
import static vn.mep.masterdata.internal.partner.PartnerFields.TAX_CODE_MESSAGE;
import static vn.mep.masterdata.internal.partner.PartnerFields.TAX_CODE_PATTERN;
import static vn.mep.masterdata.internal.partner.PartnerFields.blankToNull;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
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
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Khách hàng ({@code /api/customers}, ADR 0028). Quyền kiểm ở {@link CustomerService}; sửa, duyệt, ngừng dùng và dùng lại cần
 * {@code If-Match}. {@code GET ?status=DRAFT} là hàng chờ duyệt.
 */
@RestController
@Profile("api")
@RequestMapping("/api/customers")
public class CustomerController {

    private final CustomerService service;

    CustomerController(CustomerService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<CustomerView> list(
            @RequestParam(required = false) @Nullable String q,
            @SortableBy(
                            value = {"code", "name", "createdAt"},
                            defaultSort = "code,asc")
                    PageQuery pageQuery,
            @RequestParam(required = false) @Nullable PartnerStatus status) {
        return PageResult.of(service.page(q, status, pageQuery.toPageable())).map(CustomerController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<CustomerView> get(@PathVariable UUID id) {
        return ok(service.get(id));
    }

    @PostMapping
    public ResponseEntity<CustomerView> create(@Valid @RequestBody CustomerCreateRequest request) {
        Customer customer = service.create(
                request.code(),
                request.name().strip(),
                blankToNull(request.taxCode()),
                blankToNull(request.address()),
                request.paymentTermDays());
        return ResponseEntity.created(URI.create("/api/customers/" + customer.requireId()))
                .eTag(ETags.of(customer))
                .body(view(customer));
    }

    @PutMapping("/{id}")
    public ResponseEntity<CustomerView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody CustomerUpdateRequest request) {
        return ok(service.update(
                id,
                ETags.parseIfMatch(ifMatch),
                request.name().strip(),
                blankToNull(request.taxCode()),
                blankToNull(request.address()),
                request.paymentTermDays()));
    }

    /**
     * Đặt hạn mức công nợ: quyền riêng {@code masterdata.customer-credit-limit:update}, kiểm ở service. Giảm hoặc giữ thì có hiệu
     * lực ngay ({@code 200}). Tăng thì thành đề nghị chờ người khác duyệt (ADR 0050): {@code 202}, hạn mức trong thân chưa đổi,
     * {@code Location} trỏ tới đề nghị ở {@code /api/customer-credit-limit-changes/{id}}.
     */
    @PutMapping("/{id}/credit-limit")
    public ResponseEntity<CustomerView> setCreditLimit(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody CustomerCreditLimitRequest request) {
        CustomerService.CreditLimitResult result = service.setCreditLimit(
                id, ETags.parseIfMatch(ifMatch), request.creditLimit(), blankToNull(request.reason()));
        CustomerCreditLimitChange change = result.change();
        if (change == null) {
            return ok(result.customer());
        }
        return ResponseEntity.accepted()
                .location(URI.create("/api/customer-credit-limit-changes/" + change.requireId()))
                .eTag(ETags.of(result.customer()))
                .body(view(result.customer()));
    }

    @PostMapping("/{id}/cancel")
    public ResponseEntity<CustomerView> cancel(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return ok(service.cancel(id, ETags.parseIfMatch(ifMatch)));
    }

    @PostMapping("/{id}/approve")
    public ResponseEntity<CustomerView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return ok(service.approve(id, ETags.parseIfMatch(ifMatch)));
    }

    @PostMapping("/{id}/deactivate")
    public ResponseEntity<CustomerView> deactivate(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return ok(service.deactivate(id, ETags.parseIfMatch(ifMatch)));
    }

    @PostMapping("/{id}/reactivate")
    public ResponseEntity<CustomerView> reactivate(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return ok(service.reactivate(id, ETags.parseIfMatch(ifMatch)));
    }

    private static ResponseEntity<CustomerView> ok(Customer customer) {
        return ResponseEntity.ok().eTag(ETags.of(customer)).body(view(customer));
    }

    private static CustomerView view(Customer customer) {
        return new CustomerView(
                customer.requireId(),
                customer.getCode(),
                customer.getName(),
                customer.getTaxCode(),
                customer.getAddress(),
                customer.getPaymentTermDays(),
                customer.getCreditLimit(),
                customer.getStatus(),
                customer.getApprovedBy(),
                customer.getApprovedAt(),
                customer.getCreatedBy(),
                customer.getUpdatedBy());
    }

    public record CustomerCreateRequest(
            @NotBlank @Size(max = 50) @Pattern(regexp = CODE_PATTERN)
            String code,

            @NotBlank @Size(max = 200) String name,

            @Nullable @Pattern(regexp = TAX_CODE_PATTERN, message = TAX_CODE_MESSAGE)
            String taxCode,

            @Nullable @Size(max = 500) String address,
            @NotNull @Min(0) @Max(365) Integer paymentTermDays) {}

    /** Thay nguyên các trường sửa được (mã không đổi); trạng thái đổi qua {@code approve}, {@code deactivate}, {@code reactivate}. */
    public record CustomerUpdateRequest(
            @NotBlank @Size(max = 200) String name,

            @Nullable @Pattern(regexp = TAX_CODE_PATTERN, message = TAX_CODE_MESSAGE)
            String taxCode,

            @Nullable @Size(max = 500) String address,
            @NotNull @Min(0) @Max(365) Integer paymentTermDays) {}

    /**
     * Hạn mức công nợ phải thu, VND scale 0 (chuỗi trên dây). {@code reason} bắt buộc (10–500 ký tự) khi tăng hạn mức, bỏ qua khi
     * giảm.
     */
    public record CustomerCreditLimitRequest(
            @NotNull @DecimalMin("0") @Digits(integer = 19, fraction = 0)
            BigDecimal creditLimit,

            @Nullable @Size(max = 500) String reason) {}

    public record CustomerView(
            UUID id,
            String code,
            String name,
            @Nullable String taxCode,
            @Nullable String address,
            int paymentTermDays,
            BigDecimal creditLimit,
            PartnerStatus status,
            @Nullable UUID approvedBy,
            @Nullable Instant approvedAt,
            @Nullable UUID createdBy,
            @Nullable UUID updatedBy) {}
}
