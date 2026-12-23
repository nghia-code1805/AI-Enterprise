package vn.mep.accounting.internal.posting;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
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
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/**
 * Quy tắc hạch toán ({@code /api/posting-rules}, ADR 0033). Quyền kiểm ở {@link PostingRuleService}; sửa, ngừng dùng và dùng lại
 * cần {@code If-Match}.
 */
@RestController
@Profile("api")
@RequestMapping(PostingRuleController.BASE_PATH)
public class PostingRuleController {

    static final String BASE_PATH = "/api/posting-rules";

    private final PostingRuleService service;

    PostingRuleController(PostingRuleService service) {
        this.service = service;
    }

    /** Quy tắc (không kèm dòng), lọc theo mã sự kiện nếu có. */
    @GetMapping
    public PageResult<PostingRuleSummaryView> listPostingRules(
            @RequestParam(required = false) @Nullable @Pattern(regexp = EVENT_CODE) String eventCode,
            @SortableBy(
                            value = {"eventCode", "effectiveFrom", "createdAt"},
                            defaultSort = "eventCode,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(eventCode, pageQuery.toPageable())).map(PostingRuleController::summary);
    }

    /** Thêm quy tắc: 201 kèm {@code Location} và {@code ETag}. */
    @PostMapping
    public ResponseEntity<PostingRuleView> createPostingRule(@Valid @RequestBody PostingRuleCreateRequest request) {
        PostingRuleService.PostingRuleDetail detail = service.create(
                request.eventCode(),
                Objects.requireNonNull(request.effectiveFrom(), "effectiveFrom"),
                request.description(),
                specs(request.lines()));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + detail.rule().requireId()))
                .eTag(ETags.of(detail.rule()))
                .body(view(detail));
    }

    @GetMapping("/{id}")
    public ResponseEntity<PostingRuleView> getPostingRule(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    /** Sửa diễn giải và thay cả bộ dòng; áp cho lần hạch toán sau. */
    @PutMapping("/{id}")
    public ResponseEntity<PostingRuleView> updatePostingRule(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody PostingRuleUpdateRequest request) {
        return withETag(service.update(id, ETags.parseIfMatch(ifMatch), request.description(), specs(request.lines())));
    }

    @PostMapping("/{id}/deactivate")
    public ResponseEntity<PostingRuleView> deactivatePostingRule(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return withETag(service.deactivate(id, ETags.parseIfMatch(ifMatch)));
    }

    @PostMapping("/{id}/reactivate")
    public ResponseEntity<PostingRuleView> reactivatePostingRule(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return withETag(service.reactivate(id, ETags.parseIfMatch(ifMatch)));
    }

    static final String EVENT_CODE = "^[A-Z]{2,4}(-[A-Z]{2,6}){1,2}$";

    private static List<PostingRuleLineSpec> specs(List<PostingRuleLineRequest> lines) {
        return lines.stream()
                .map(line -> new PostingRuleLineSpec(
                        Objects.requireNonNull(line.side(), "side"),
                        blankToNull(line.accountCode()),
                        blankToNull(line.accountField()),
                        line.amountField().strip(),
                        blankToNull(line.foreachField()),
                        line.partnerType(),
                        blankToNull(line.partnerField()),
                        blankToNull(line.orgUnitField()),
                        blankToNull(line.settleDocType()),
                        blankToNull(line.settleDocField()),
                        blankToNull(line.productionOrderField())))
                .toList();
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static ResponseEntity<PostingRuleView> withETag(PostingRuleService.PostingRuleDetail detail) {
        return ResponseEntity.ok().eTag(ETags.of(detail.rule())).body(view(detail));
    }

    private static PostingRuleSummaryView summary(PostingRule rule) {
        return new PostingRuleSummaryView(
                rule.requireId(),
                rule.getEventCode(),
                rule.getEffectiveFrom(),
                rule.getStatus(),
                rule.getDescription(),
                Objects.requireNonNull(rule.getVersion(), "version"));
    }

    private static PostingRuleView view(PostingRuleService.PostingRuleDetail detail) {
        PostingRule rule = detail.rule();
        List<PostingRuleLineView> lines = new ArrayList<>();
        for (int i = 0; i < detail.lines().size(); i++) {
            PostingRuleLineSpec line = detail.lines().get(i);
            lines.add(new PostingRuleLineView(
                    i + 1,
                    line.side(),
                    line.accountCode(),
                    line.accountField(),
                    line.amountField(),
                    line.foreachField(),
                    line.partnerType(),
                    line.partnerField(),
                    line.orgUnitField(),
                    line.settleDocType(),
                    line.settleDocField(),
                    line.productionOrderField()));
        }
        return new PostingRuleView(
                rule.requireId(),
                rule.getEventCode(),
                rule.getEffectiveFrom(),
                rule.getStatus(),
                rule.getDescription(),
                lines,
                Objects.requireNonNull(rule.getVersion(), "version"));
    }

    /** Thân thêm quy tắc. */
    public record PostingRuleCreateRequest(
            @NotBlank @Pattern(regexp = EVENT_CODE) String eventCode,
            @NotNull LocalDate effectiveFrom,
            @NotBlank @Size(max = 500) String description,

            @NotNull @Size(min = 2, max = PostingRuleService.MAX_LINES)
            List<@NotNull @Valid PostingRuleLineRequest> lines) {}

    /** Thân sửa quy tắc: diễn giải và cả bộ dòng (mã sự kiện, ngày hiệu lực không đổi). */
    public record PostingRuleUpdateRequest(
            @NotBlank @Size(max = 500) String description,

            @NotNull @Size(min = 2, max = PostingRuleService.MAX_LINES)
            List<@NotNull @Valid PostingRuleLineRequest> lines) {}

    /**
     * Một dòng quy tắc: đúng một trong {@code accountCode} (số hiệu cố định) và {@code accountField} (đường dẫn trường chứa số
     * hiệu); đường dẫn là tên ghép bằng dấu chấm, {@code line.…} chỉ khi có {@code foreachField}. {@code settleDocType} và
     * {@code settleDocField} (cùng có hoặc cùng không, cần đối tượng) chỉ đích danh chứng từ mà dòng đóng (ADR 0034).
     * {@code productionOrderField} là đường dẫn id lệnh sản xuất của dòng 154, 621, 622, 627 (GĐ 3).
     */
    public record PostingRuleLineRequest(
            @NotNull PostingSide side,
            @Nullable @Size(max = 20) String accountCode,
            @Nullable @Size(max = 100) String accountField,
            @NotBlank @Size(max = 100) String amountField,
            @Nullable @Size(max = 100) String foreachField,
            @Nullable PartnerType partnerType,
            @Nullable @Size(max = 100) String partnerField,
            @Nullable @Size(max = 100) String orgUnitField,
            @Nullable @Size(max = 30) String settleDocType,
            @Nullable @Size(max = 100) String settleDocField,
            @Nullable @Size(max = 100) String productionOrderField) {}

    public record PostingRuleSummaryView(
            UUID id,
            String eventCode,
            LocalDate effectiveFrom,
            PostingRuleStatus status,
            String description,
            long version) {}

    public record PostingRuleLineView(
            int lineNo,
            PostingSide side,
            @Nullable String accountCode,
            @Nullable String accountField,
            String amountField,
            @Nullable String foreachField,
            @Nullable PartnerType partnerType,
            @Nullable String partnerField,
            @Nullable String orgUnitField,
            @Nullable String settleDocType,
            @Nullable String settleDocField,
            @Nullable String productionOrderField) {}

    public record PostingRuleView(
            UUID id,
            String eventCode,
            LocalDate effectiveFrom,
            PostingRuleStatus status,
            String description,
            List<PostingRuleLineView> lines,
            long version) {}
}
