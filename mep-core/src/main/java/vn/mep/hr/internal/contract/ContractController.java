package vn.mep.hr.internal.contract;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** API hợp đồng lao động và phụ lục ({@code /api/contracts}, ADR 0056). {@code wage} trống khi người gọi không giữ {@code hr.salary:read}. */
@RestController
@Profile("api")
@RequestMapping(ContractController.BASE_PATH)
public class ContractController {

    static final String BASE_PATH = "/api/contracts";

    /** Số hợp đồng tối đa của một lần trình hoặc duyệt nhiều bản. */
    static final int MAX_BATCH = 200;

    private final ContractService service;

    ContractController(ContractService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<ContractView> list(
            @RequestParam(required = false) @Nullable UUID employeeId,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @RequestParam(required = false) @Nullable DocumentStatus status,
            @SortableBy(
                            value = {"effectiveFrom", "docDate", "docNo", "createdAt"},
                            defaultSort = "effectiveFrom,desc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(employeeId, orgUnitId, status, pageQuery.toPageable()))
                .map(ContractController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<ContractView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    /** Điều khoản có hiệu lực của một nhân viên ở một ngày; 404 khi ngày đó không có hợp đồng. */
    @GetMapping("/effective")
    public ResponseEntity<ContractView> effective(
            @RequestParam UUID employeeId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return withETag(service.effective(employeeId, date)
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.NOT_FOUND, "Nhân viên không có hợp đồng hiệu lực ở ngày " + date + ".")));
    }

    @PostMapping
    public ResponseEntity<ContractView> create(@Valid @RequestBody ContractWriteRequest request) {
        Contract contract = service.create(input(request));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + contract.requireId()))
                .eTag(ETags.of(contract))
                .body(view(contract));
    }

    @PutMapping("/{id}")
    public ResponseEntity<ContractView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody ContractWriteRequest request) {
        return withETag(service.update(id, ETags.parseIfMatch(ifMatch), input(request)));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.delete(id, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/submit")
    public ResponseEntity<ContractView> submit(
            @PathVariable UUID id, @Valid @RequestBody(required = false) @Nullable ContractCommentRequest request) {
        return withETag(service.submit(id, request == null ? null : request.comment()));
    }

    @PostMapping("/{id}/approve")
    public ResponseEntity<ContractView> approve(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable ContractApproveRequest request) {
        return withETag(service.approve(
                id,
                ETags.parseIfMatch(ifMatch),
                request == null ? null : request.comment(),
                request == null ? null : request.exceptionReason()));
    }

    @PostMapping("/{id}/return")
    public ResponseEntity<ContractView> returnToDraft(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody(required = false) @Nullable ContractCommentRequest request) {
        return withETag(
                service.returnToDraft(id, ETags.parseIfMatch(ifMatch), request == null ? null : request.comment()));
    }

    /** Cảnh báo của hợp đồng (dưới lương tối thiểu vùng), xem trước khi trình; rỗng khi không có gì. */
    @GetMapping("/{id}/warnings")
    public List<String> warnings(@PathVariable UUID id) {
        return service.warnings(id);
    }

    /** Trình nhiều hợp đồng cùng lúc: tất cả hoặc không bản nào. */
    @PostMapping("/submit-batch")
    public List<ContractBatchResult> submitBatch(@Valid @RequestBody ContractBatchRequest request) {
        return results(service.submitBatch(items(request), request.comment()));
    }

    /** Duyệt nhiều hợp đồng cùng lúc: tất cả hoặc không bản nào. */
    @PostMapping("/approve-batch")
    public List<ContractBatchResult> approveBatch(@Valid @RequestBody ContractBatchRequest request) {
        return results(service.approveBatch(items(request), request.comment()));
    }

    @GetMapping("/{id}/history")
    public List<DocumentHistoryEntry> history(@PathVariable UUID id) {
        return service.history(id);
    }

    private static List<ContractService.BatchItem> items(ContractBatchRequest request) {
        return request.items().stream()
                .map(item -> new ContractService.BatchItem(item.id(), item.version()))
                .toList();
    }

    private static List<ContractBatchResult> results(List<Contract> contracts) {
        return contracts.stream()
                .map(contract -> new ContractBatchResult(
                        contract.requireId(),
                        contract.getDocNo(),
                        contract.getStatus(),
                        Objects.requireNonNull(contract.getVersion(), "version")))
                .toList();
    }

    private static ContractService.ContractInput input(ContractWriteRequest request) {
        return new ContractService.ContractInput(
                request.orgUnitId(),
                request.docDate(),
                request.employeeId(),
                request.baseContractId(),
                new Contract.Terms(
                        request.contractType(),
                        request.effectiveFrom(),
                        request.endDate(),
                        request.wageType(),
                        request.wage(),
                        request.taxMethod(),
                        request.socialInsurance(),
                        request.healthInsurance(),
                        request.unemploymentInsurance()),
                allowances(request.allowances()));
    }

    private static @Nullable List<ContractComponent.Allowance> allowances(
            @Nullable List<ContractAllowanceRequest> allowances) {
        return allowances == null
                ? null
                : allowances.stream()
                        .map(allowance -> new ContractComponent.Allowance(allowance.componentId(), allowance.amount()))
                        .toList();
    }

    private static ResponseEntity<ContractView> withETag(Contract contract) {
        return ResponseEntity.ok().eTag(ETags.of(contract)).body(view(contract));
    }

    private static ContractView view(Contract contract) {
        Contract.Terms terms = contract.terms();
        return new ContractView(
                contract.requireId(),
                contract.getDocNo(),
                contract.getDocDate(),
                contract.getOrgUnitId(),
                contract.getStatus(),
                contract.getEmployeeId(),
                contract.getKind(),
                contract.getBaseContractId(),
                terms.contractType(),
                terms.effectiveFrom(),
                terms.endDate(),
                terms.wageType(),
                ContractService.wageVisible() ? terms.wage() : null,
                terms.taxMethod(),
                terms.socialInsurance(),
                terms.healthInsurance(),
                terms.unemploymentInsurance(),
                contract.allowances().stream()
                        .map(allowance -> new ContractAllowanceView(
                                allowance.componentId(), ContractService.wageVisible() ? allowance.amount() : null))
                        .toList(),
                Objects.requireNonNull(contract.getVersion(), "version"));
    }

    /**
     * Có {@code baseContractId} là phụ lục của hợp đồng đó, mang đủ mọi điều khoản; {@code orgUnitId} là pháp nhân ký. {@code allowances} thay cả
     * bộ phụ cấp; bỏ trống khi sửa là giữ nguyên.
     */
    public record ContractWriteRequest(
            @NotNull UUID orgUnitId,
            @NotNull LocalDate docDate,
            @NotNull UUID employeeId,
            @Nullable UUID baseContractId,
            @NotNull ContractType contractType,
            @NotNull LocalDate effectiveFrom,
            @Nullable LocalDate endDate,
            @NotNull WageType wageType,

            @NotNull @Positive @Digits(integer = 15, fraction = 0)
            BigDecimal wage,

            @NotNull TaxMethod taxMethod,
            @NotNull Boolean socialInsurance,
            @NotNull Boolean healthInsurance,
            @NotNull Boolean unemploymentInsurance,

            @Nullable @Size(max = 50) List<@NotNull @Valid ContractAllowanceRequest> allowances) {}

    /** {@code componentId} là khoản lương loại {@code CONTRACT}. */
    public record ContractAllowanceRequest(
            @NotNull UUID componentId,

            @NotNull @Positive @Digits(integer = 15, fraction = 0)
            BigDecimal amount) {}

    /** {@code amount} trống khi người xem không có quyền xem lương. */
    public record ContractAllowanceView(
            UUID componentId, @Nullable BigDecimal amount) {}

    public record ContractCommentRequest(
            @Nullable @Size(max = 500) String comment) {}

    public record ContractApproveRequest(
            @Nullable String comment, @Nullable String exceptionReason) {}

    public record ContractBatchRequest(
            @NotNull @Size(min = 1, max = MAX_BATCH) List<@NotNull @Valid ContractBatchItem> items,
            @Nullable @Size(max = 500) String comment) {}

    public record ContractBatchItem(
            @NotNull UUID id, @NotNull Long version) {}

    public record ContractBatchResult(UUID id, @Nullable String docNo, DocumentStatus status, long version) {}

    public record ContractView(
            UUID id,
            @Nullable String docNo,
            LocalDate docDate,
            UUID orgUnitId,
            DocumentStatus status,
            UUID employeeId,
            ContractKind kind,
            @Nullable UUID baseContractId,
            ContractType contractType,
            LocalDate effectiveFrom,
            @Nullable LocalDate endDate,
            WageType wageType,
            @Nullable BigDecimal wage,
            TaxMethod taxMethod,
            boolean socialInsurance,
            boolean healthInsurance,
            boolean unemploymentInsurance,
            List<ContractAllowanceView> allowances,
            long version) {}
}
