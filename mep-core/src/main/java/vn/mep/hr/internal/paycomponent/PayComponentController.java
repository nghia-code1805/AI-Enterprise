package vn.mep.hr.internal.paycomponent;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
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
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Khoản lương tự khai và phiên bản công thức (thiết kế GĐ 4 mục 5). */
@RestController
@Profile("api")
@RequestMapping(PayComponentController.BASE_PATH)
public class PayComponentController {

    static final String BASE_PATH = "/api/pay-components";

    private final PayComponentService service;

    PayComponentController(PayComponentService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<PayComponentView> list(
            @RequestParam(required = false) @Nullable PayComponentKind kind,
            @RequestParam(required = false) @Nullable PayAppliesTo appliesTo,
            @SortableBy(
                            value = {"printOrder", "code", "name", "createdAt"},
                            defaultSort = "printOrder,asc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(kind, appliesTo, pageQuery.toPageable()))
                .map(PayComponentController::view);
    }

    /** Biến và khoản hệ thống: tên có {@code readable} thì gọi được trong công thức. */
    @GetMapping("/built-in-names")
    @PreAuthorize("hasAuthority('hr.pay-component:read')")
    public List<PayBuiltInName> builtInNames() {
        return Stream.concat(
                        Arrays.stream(PayVariable.values())
                                .map(variable ->
                                        new PayBuiltInName(variable.name(), null, variable.description(), true)),
                        Arrays.stream(SystemPayComponent.values())
                                .map(component -> new PayBuiltInName(
                                        component.name(),
                                        component.kind(),
                                        component.displayName(),
                                        component.readable())))
                .toList();
    }

    @GetMapping("/{id}")
    public ResponseEntity<PayComponentView> get(@PathVariable UUID id) {
        return withETag(service.get(id));
    }

    @PostMapping
    public ResponseEntity<PayComponentView> create(@Valid @RequestBody PayComponentCreateRequest request) {
        PayComponent component = service.create(
                request.code(), request.name(), request.kind(), request.appliesTo(), request.printOrder());
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + component.requireId()))
                .eTag(ETags.of(component))
                .body(view(component));
    }

    /** Đổi tên và thứ tự in; mã, loại và cách áp dụng không đổi được. */
    @PutMapping("/{id}")
    public ResponseEntity<PayComponentView> update(
            @PathVariable UUID id,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody PayComponentUpdateRequest request) {
        return withETag(service.update(id, ETags.parseIfMatch(ifMatch), request.name(), request.printOrder()));
    }

    /** Kiểm cú pháp và tính thử, không lưu; công thức sai vẫn trả 200 kèm {@code problem}. */
    @PostMapping("/formula-check")
    public PayFormulaCheckResult checkFormula(@Valid @RequestBody PayFormulaCheckRequest request) {
        Map<String, BigDecimal> values = request.values();
        PayComponentService.FormulaTrial trial =
                service.tryFormula(request.formula(), values == null ? Map.of() : values);
        return new PayFormulaCheckResult(List.copyOf(trial.names()), trial.problem(), trial.result());
    }

    @GetMapping("/{id}/versions")
    public List<PayComponentVersionView> versions(@PathVariable UUID id) {
        return service.versions(id).stream().map(PayComponentController::view).toList();
    }

    @GetMapping("/{id}/versions/{versionId}")
    public ResponseEntity<PayComponentVersionView> version(@PathVariable UUID id, @PathVariable UUID versionId) {
        return withETag(service.version(id, versionId));
    }

    @PostMapping("/{id}/versions")
    public ResponseEntity<PayComponentVersionView> createVersion(
            @PathVariable UUID id, @Valid @RequestBody PayComponentVersionRequest request) {
        PayComponentVersion version = service.createVersion(id, content(request));
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + id + "/versions/" + version.requireId()))
                .eTag(ETags.of(version))
                .body(view(version));
    }

    @PutMapping("/{id}/versions/{versionId}")
    public ResponseEntity<PayComponentVersionView> updateVersion(
            @PathVariable UUID id,
            @PathVariable UUID versionId,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody PayComponentVersionRequest request) {
        return withETag(service.updateVersion(id, versionId, ETags.parseIfMatch(ifMatch), content(request)));
    }

    @DeleteMapping("/{id}/versions/{versionId}")
    public ResponseEntity<Void> deleteVersion(
            @PathVariable UUID id,
            @PathVariable UUID versionId,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        service.deleteVersion(id, versionId, ETags.parseIfMatch(ifMatch));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/versions/{versionId}/activate")
    public ResponseEntity<PayComponentVersionView> activate(
            @PathVariable UUID id,
            @PathVariable UUID versionId,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return withETag(service.activate(id, versionId, ETags.parseIfMatch(ifMatch)));
    }

    @PostMapping("/{id}/versions/{versionId}/deactivate")
    public ResponseEntity<PayComponentVersionView> deactivate(
            @PathVariable UUID id,
            @PathVariable UUID versionId,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch) {
        return withETag(service.deactivate(id, versionId, ETags.parseIfMatch(ifMatch)));
    }

    private static PayComponentVersion.Content content(PayComponentVersionRequest request) {
        return new PayComponentVersion.Content(
                request.effectiveFrom(),
                request.formula().strip(),
                request.taxTreatment(),
                request.exemptParam(),
                request.exemptAmount(),
                Boolean.TRUE.equals(request.insurable()),
                Boolean.TRUE.equals(request.overtimeBase()),
                request.accountCode());
    }

    private static ResponseEntity<PayComponentView> withETag(PayComponent component) {
        return ResponseEntity.ok().eTag(ETags.of(component)).body(view(component));
    }

    private static ResponseEntity<PayComponentVersionView> withETag(PayComponentVersion version) {
        return ResponseEntity.ok().eTag(ETags.of(version)).body(view(version));
    }

    private static PayComponentView view(PayComponent component) {
        return new PayComponentView(
                component.requireId(),
                component.getCode(),
                component.getName(),
                component.getKind(),
                component.getAppliesTo(),
                component.getPrintOrder(),
                Objects.requireNonNull(component.getVersion(), "version"));
    }

    private static PayComponentVersionView view(PayComponentVersion version) {
        PayComponentVersion.Content content = version.content();
        return new PayComponentVersionView(
                version.requireId(),
                version.getComponentId(),
                version.getVersionNo(),
                version.getStatus(),
                content.effectiveFrom(),
                content.formula(),
                content.taxTreatment(),
                content.exemptParam(),
                content.exemptAmount(),
                content.insurable(),
                content.overtimeBase(),
                content.accountCode(),
                Objects.requireNonNull(version.getVersion(), "version"));
    }

    public record PayComponentCreateRequest(
            @NotNull
            @Size(max = 40)
            @Pattern(regexp = "[A-Z][A-Z0-9_]*", message = "Chữ hoa, chữ số và gạch dưới, bắt đầu bằng chữ")
            String code,

            @NotBlank @Size(max = 200) String name,
            @NotNull PayComponentKind kind,
            @NotNull PayAppliesTo appliesTo,
            @NotNull @Min(0) @Max(9999) Integer printOrder) {}

    public record PayComponentUpdateRequest(
            @NotBlank @Size(max = 200) String name,
            @NotNull @Min(0) @Max(9999) Integer printOrder) {}

    /**
     * {@code taxTreatment} bắt buộc với khoản thu nhập và để trống với loại khác; {@code EXEMPT_UP_TO} kèm đúng một trong hai: {@code exemptParam}
     * (khóa tham số pháp lý) hoặc {@code exemptAmount}.
     */
    public record PayComponentVersionRequest(
            @NotNull LocalDate effectiveFrom,
            @NotBlank @Size(max = Formula.MAX_LENGTH) String formula,
            @Nullable TaxTreatment taxTreatment,
            @Nullable @Size(max = 100) String exemptParam,
            @Nullable BigDecimal exemptAmount,
            @Nullable Boolean insurable,
            @Nullable Boolean overtimeBase,

            @Nullable @Pattern(regexp = "[0-9]{3,20}", message = "Số hiệu tài khoản từ 3 đến 20 chữ số")
            String accountCode) {}

    public record PayFormulaCheckRequest(
            @NotNull @Size(max = 2000) String formula,
            @Nullable @Size(max = 100) Map<String, @NotNull BigDecimal> values) {}

    public record PayFormulaCheckResult(
            List<String> names,
            @Nullable String problem,
            @Nullable BigDecimal result) {}

    public record PayBuiltInName(String name, @Nullable PayComponentKind kind, String description, boolean readable) {}

    public record PayComponentView(
            UUID id,
            String code,
            String name,
            PayComponentKind kind,
            PayAppliesTo appliesTo,
            int printOrder,
            long version) {}

    public record PayComponentVersionView(
            UUID id,
            UUID componentId,
            int versionNo,
            PayVersionStatus status,
            LocalDate effectiveFrom,
            String formula,
            @Nullable TaxTreatment taxTreatment,
            @Nullable String exemptParam,
            @Nullable BigDecimal exemptAmount,
            boolean insurable,
            boolean overtimeBase,
            @Nullable String accountCode,
            long version) {}
}
