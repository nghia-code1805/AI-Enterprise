package vn.mep.finance.internal.bank;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Lấy sao kê từ ngân hàng ({@code /api/bank-statement-requests}). Quyền kiểm ở {@link BankStatementRequestService}. */
@RestController
@Profile("api")
@RequestMapping(BankStatementRequestController.BASE_PATH)
public class BankStatementRequestController {

    static final String BASE_PATH = "/api/bank-statement-requests";

    private final BankStatementRequestService service;

    BankStatementRequestController(BankStatementRequestService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<BankStatementRequestView> list(
            @RequestParam(required = false) @Nullable UUID cashAccountId,
            @SortableBy(
                            value = {"createdAt"},
                            defaultSort = "createdAt,desc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(cashAccountId, pageQuery.toPageable()))
                .map(BankStatementRequestController::view);
    }

    @GetMapping("/{id}")
    public BankStatementRequestView get(@PathVariable UUID id) {
        return view(service.get(id));
    }

    /**
     * Yêu cầu lấy sao kê. Kết quả về sau vài phút; giao diện biết xong qua {@code GET /api/updates} (topic
     * {@code fin.bank_statement_request}).
     */
    @PostMapping
    public ResponseEntity<BankStatementRequestView> request(@Valid @RequestBody BankStatementRequestBody body) {
        BankStatementRequest request = service.request(body.cashAccountId(), body.periodFrom(), body.periodTo());
        return ResponseEntity.accepted()
                .location(URI.create(BASE_PATH + "/" + request.requireId()))
                .body(view(request));
    }

    private static BankStatementRequestView view(BankStatementRequest request) {
        return new BankStatementRequestView(
                request.requireId(),
                request.getCashAccountId(),
                request.getPeriodFrom(),
                request.getPeriodTo(),
                request.getStatus(),
                request.getStatementId(),
                request.getError(),
                Objects.requireNonNull(request.getCreatedAt(), "createdAt"),
                Objects.requireNonNull(request.getUpdatedAt(), "updatedAt"));
    }

    /**
     * @param periodFrom ngày đầu
     * @param periodTo   ngày cuối, trước hôm nay; mỗi lần tối đa 31 ngày
     */
    public record BankStatementRequestBody(
            @NotNull UUID cashAccountId,
            @NotNull LocalDate periodFrom,
            @NotNull LocalDate periodTo) {}

    /**
     * @param statementId sao kê đã nhập; trống khi {@code DONE} mà khoảng ngày không có giao dịch nào
     * @param error       lý do, chỉ khi {@code FAILED}
     */
    public record BankStatementRequestView(
            UUID id,
            UUID cashAccountId,
            LocalDate periodFrom,
            LocalDate periodTo,
            BankStatementRequestStatus status,
            @Nullable UUID statementId,
            @Nullable String error,
            Instant createdAt,
            Instant updatedAt) {}
}
