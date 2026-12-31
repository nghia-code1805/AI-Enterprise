package vn.mep.accounting.internal.allocation;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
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
 * Thẻ chi phí chờ phân bổ ({@code /api/deferred-expenses}, ADR 0039): đọc, và đổi tên, bộ phận, tài khoản chi phí; số liệu do chứng
 * từ sinh ra và đổi.
 */
@RestController
@Profile("api")
@RequestMapping("/api/deferred-expenses")
public class DeferredExpenseController {

    private final DeferredExpenseService service;

    DeferredExpenseController(DeferredExpenseService service) {
        this.service = service;
    }

    /** Thẻ ở phạm vi của người xem; {@code q} tìm trong mã và tên. */
    @GetMapping
    public PageResult<DeferredExpenseView> list(
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false) @Nullable DeferredExpenseStatus status,
            @RequestParam(required = false) @Nullable UUID orgUnitId,
            @SortableBy(
                            value = {"code", "name", "allocationStart", "totalAmount"},
                            defaultSort = "code,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(q, status, orgUnitId, pageQuery.toPageable()))
                .map(DeferredExpenseController::view);
    }

    @GetMapping("/{id}")
    public ResponseEntity<DeferredExpenseView> get(@PathVariable UUID id) {
        DeferredExpense card = service.get(id);
        return ResponseEntity.ok().eTag(ETags.of(card)).body(view(card));
    }

    /** Đổi tên, bộ phận chịu chi phí và tài khoản chi phí (ảnh hưởng các lần phân bổ sau). */
    @PutMapping("/{id}")
    public ResponseEntity<DeferredExpenseView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody DeferredExpenseUpdateRequest request) {
        DeferredExpense card = service.update(
                id,
                ETags.parseIfMatch(ifMatch),
                request.name().strip(),
                Objects.requireNonNull(request.orgUnitId(), "orgUnitId"),
                request.expenseAccount().strip());
        return ResponseEntity.ok().eTag(ETags.of(card)).body(view(card));
    }

    private static DeferredExpenseView view(DeferredExpense card) {
        return new DeferredExpenseView(
                card.requireId(),
                card.getCode(),
                card.getName(),
                card.getOrgUnitId(),
                card.getDeferredAccount(),
                card.getExpenseAccount(),
                card.getTotalAmount(),
                card.getAllocatedAmount(),
                card.getRemainingAmount(),
                card.getPeriods(),
                card.getAllocationStart(),
                card.getRecognitionId(),
                card.getSourceDocType(),
                card.getSourceDocId(),
                card.getStatus(),
                card.getEndedOn(),
                card.getDisposalId(),
                card.getCancelledOn(),
                card.getCancelDocId(),
                Objects.requireNonNull(card.getVersion(), "version"));
    }

    /** Thân đổi thẻ: tên, bộ phận chịu chi phí và tài khoản chi phí. */
    public record DeferredExpenseUpdateRequest(
            @NotBlank @Size(max = 200) String name,
            @NotNull UUID orgUnitId,
            @NotBlank @Size(max = 20) String expenseAccount) {}

    /** Nguồn của thẻ: chứng từ ghi nhận, hoặc {@code sourceDoc…} (phiếu xuất dùng chung); trống cả hai là thẻ nhập đầu kỳ. */
    public record DeferredExpenseView(
            UUID id,
            String code,
            String name,
            UUID orgUnitId,
            String deferredAccount,
            String expenseAccount,
            BigDecimal totalAmount,
            BigDecimal allocatedAmount,
            BigDecimal remainingAmount,
            int periods,
            LocalDate allocationStart,
            @Nullable UUID recognitionId,
            @Nullable String sourceDocType,
            @Nullable UUID sourceDocId,
            DeferredExpenseStatus status,
            @Nullable LocalDate endedOn,
            @Nullable UUID disposalId,
            @Nullable LocalDate cancelledOn,
            @Nullable UUID cancelDocId,
            long version) {}
}
