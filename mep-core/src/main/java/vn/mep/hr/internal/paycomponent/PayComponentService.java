package vn.mep.hr.internal.paycomponent;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.hr.internal.HrLocks;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Khoản lương tự khai và các phiên bản công thức (quyền {@code hr.pay-component:read|create|update}, ADR 0057). Mọi thao tác đổi phiên bản xếp hàng ở
 * một khóa theo tenant, vì vòng phụ thuộc chỉ thấy được khi xét chung mọi khoản đang dùng.
 */
@Service
public class PayComponentService {

    static final String TOPIC = "hr.pay_component";

    /** Khóa tham số pháp lý dùng làm mức miễn thuế. */
    private static final String EXEMPT_PREFIX = "pit.exempt.";

    private static final BigDecimal MAX_AMOUNT = BigDecimal.TEN.pow(15);

    private final PayComponentRepository components;
    private final PayComponentVersionRepository versions;
    private final HrLocks locks;
    private final PlatformApi platform;

    PayComponentService(
            PayComponentRepository components,
            PayComponentVersionRepository versions,
            HrLocks locks,
            PlatformApi platform) {
        this.components = components;
        this.versions = versions;
        this.locks = locks;
        this.platform = platform;
    }

    /** Kết quả thử một công thức; có {@code problem} thì không có {@code result}. */
    public record FormulaTrial(
            Set<String> names,
            @Nullable String problem,
            @Nullable BigDecimal result) {}

    @PreAuthorize("hasAuthority('hr.pay-component:read')")
    @Transactional(readOnly = true)
    public Page<PayComponent> page(
            @Nullable PayComponentKind kind, @Nullable PayAppliesTo appliesTo, Pageable pageable) {
        return components.search(kind, appliesTo, pageable);
    }

    @PreAuthorize("hasAuthority('hr.pay-component:read')")
    @Transactional(readOnly = true)
    public PayComponent get(UUID id) {
        return find(id);
    }

    /** Mọi phiên bản của một khoản, mới nhất trước. */
    @PreAuthorize("hasAuthority('hr.pay-component:read')")
    @Transactional(readOnly = true)
    public List<PayComponentVersion> versions(UUID componentId) {
        return versions.findByComponentIdOrderByVersionNoDesc(find(componentId).requireId());
    }

    @PreAuthorize("hasAuthority('hr.pay-component:read')")
    @Transactional(readOnly = true)
    public PayComponentVersion version(UUID componentId, UUID versionId) {
        return versions.findById(versionId)
                .filter(version -> version.getComponentId().equals(componentId))
                .orElseThrow(() -> notFound("phiên bản", versionId));
    }

    /** @throws BusinessException {@code PAY_COMPONENT_CODE_TAKEN}, {@code PAY_COMPONENT_INVALID} */
    @PreAuthorize("hasAuthority('hr.pay-component:create')")
    @Transactional
    public PayComponent create(
            String code, String name, PayComponentKind kind, PayAppliesTo appliesTo, int printOrder) {
        locks.lock(TOPIC);
        if (FormulaGraph.reserved(code)) {
            throw invalid(List.of(new FieldViolation("code", "Tên này là của hệ thống, chọn mã khác.")));
        }
        if (components.findByCode(code).isPresent()) {
            throw new BusinessException(HrErrorCode.PAY_COMPONENT_CODE_TAKEN, "Mã khoản lương \"" + code + "\" đã có.");
        }
        return saved(new PayComponent(code, name, kind, appliesTo, printOrder));
    }

    @PreAuthorize("hasAuthority('hr.pay-component:update')")
    @Transactional
    public PayComponent update(UUID id, long expectedVersion, String name, int printOrder) {
        PayComponent component = find(id);
        ETags.requireVersion(component, expectedVersion);
        component.change(name, printOrder);
        return saved(component);
    }

    /** Lập phiên bản nháp. @throws BusinessException {@code PAY_COMPONENT_INVALID} */
    @PreAuthorize("hasAuthority('hr.pay-component:create')")
    @Transactional
    public PayComponentVersion createVersion(UUID componentId, PayComponentVersion.Content content) {
        locks.lock(TOPIC);
        PayComponent component = find(componentId);
        requireValid(component, content);
        return saved(new PayComponentVersion(componentId, versions.lastVersionNo(componentId) + 1, content));
    }

    @PreAuthorize("hasAuthority('hr.pay-component:update')")
    @Transactional
    public PayComponentVersion updateVersion(
            UUID componentId, UUID versionId, long expectedVersion, PayComponentVersion.Content content) {
        PayComponentVersion version = locked(componentId, versionId, expectedVersion);
        version.requireDraft();
        requireValid(find(componentId), content);
        version.change(content);
        return saved(version);
    }

    @PreAuthorize("hasAuthority('hr.pay-component:update')")
    @Transactional
    public void deleteVersion(UUID componentId, UUID versionId, long expectedVersion) {
        PayComponentVersion version = locked(componentId, versionId, expectedVersion);
        version.requireDraft();
        versions.delete(version);
        versions.flush();
        platform.notifyChange(TOPIC, componentId);
    }

    /** Đưa bản nháp vào dùng và khóa nội dung. @throws BusinessException {@code PAY_COMPONENT_INVALID}, {@code PAY_COMPONENT_INVALID_STATE} */
    @PreAuthorize("hasAuthority('hr.pay-component:update')")
    @Transactional
    public PayComponentVersion activate(UUID componentId, UUID versionId, long expectedVersion) {
        PayComponentVersion version = locked(componentId, versionId, expectedVersion);
        version.requireDraft();
        LocalDate from = version.content().effectiveFrom();
        if (versions.active().stream().anyMatch(other -> sameStart(other, componentId, from))) {
            throw invalid(List.of(
                    new FieldViolation("effectiveFrom", "Khoản này đã có phiên bản đang dùng từ ngày " + from + ".")));
        }
        requireValid(find(componentId), version.content());
        version.activate();
        return saved(version);
    }

    /** Ngừng dùng: phiên bản trước đó (nếu có) hiệu lực trở lại. @throws BusinessException như {@link #activate} */
    @PreAuthorize("hasAuthority('hr.pay-component:update')")
    @Transactional
    public PayComponentVersion deactivate(UUID componentId, UUID versionId, long expectedVersion) {
        PayComponentVersion version = locked(componentId, versionId, expectedVersion);
        version.deactivate();
        List<PayComponentVersion> remaining = versions.active().stream()
                .filter(other -> !other.requireId().equals(versionId))
                .toList();
        FormulaGraph.problem(graph(remaining)).ifPresent(problem -> {
            throw invalid(List.of(new FieldViolation("status", "Còn khoản khác cần phiên bản này. " + problem)));
        });
        if (remaining.stream().noneMatch(other -> other.getComponentId().equals(componentId))
                && components.usedByContract(componentId)) {
            throw invalid(List.of(new FieldViolation(
                    "status", "Khoản này còn trên hợp đồng nên phải giữ ít nhất một phiên bản đang dùng.")));
        }
        return saved(version);
    }

    /** Kiểm công thức và tính thử với số nhập tay; tên không cho số thì tính là 0. Không lưu gì. */
    @PreAuthorize("hasAuthority('hr.pay-component:read')")
    @Transactional(readOnly = true)
    public FormulaTrial tryFormula(String text, Map<String, BigDecimal> values) {
        Formula formula;
        try {
            formula = Formula.parse(text);
        } catch (FormulaException e) {
            return new FormulaTrial(Set.of(), e.problem(), null);
        }
        Set<String> unknown = new HashSet<>(formula.names());
        unknown.removeAll(FormulaGraph.BUILT_IN);
        components.findAll().forEach(component -> unknown.remove(component.getCode()));
        if (!unknown.isEmpty()) {
            return new FormulaTrial(
                    formula.names(),
                    "Không có khoản hay biến: "
                            + String.join(", ", unknown.stream().sorted().toList()) + ".",
                    null);
        }
        try {
            BigDecimal result = formula.evaluate(name -> values.getOrDefault(name, BigDecimal.ZERO));
            return new FormulaTrial(formula.names(), null, Amounts.vnd(result));
        } catch (FormulaException e) {
            return new FormulaTrial(formula.names(), e.problem(), null);
        }
    }

    private PayComponentVersion locked(UUID componentId, UUID versionId, long expectedVersion) {
        locks.lock(TOPIC);
        PayComponentVersion version =
                versions.findForUpdate(componentId, versionId).orElseThrow(() -> notFound("phiên bản", versionId));
        ETags.requireVersion(version, expectedVersion);
        return version;
    }

    private void requireValid(PayComponent component, PayComponentVersion.Content content) {
        List<FieldViolation> violations = new ArrayList<>();
        checkFormula(component, content, violations);
        checkTax(component, content, violations);
        if ((content.insurable() || content.overtimeBase())
                && (component.getKind() != PayComponentKind.EARNING
                        || component.getAppliesTo() != PayAppliesTo.CONTRACT)) {
            violations.add(new FieldViolation(
                    content.insurable() ? "insurable" : "overtimeBase",
                    "Chỉ khoản thu nhập ghi trên hợp đồng mới tính vào lương đóng bảo hiểm và đơn giá làm thêm."));
        }
        if (component.getKind() != PayComponentKind.EARNING && content.accountCode() == null) {
            violations.add(
                    new FieldViolation("accountCode", "Khoản khấu trừ và chi phí doanh nghiệp cần tài khoản Có."));
        }
        if (!violations.isEmpty()) {
            throw invalid(violations);
        }
    }

    private void checkFormula(
            PayComponent component, PayComponentVersion.Content content, List<FieldViolation> violations) {
        try {
            Formula formula = Formula.parse(content.formula());
            if (component.getAppliesTo() == PayAppliesTo.ALL && formula.names().contains(PayVariable.AMOUNT.name())) {
                violations.add(new FieldViolation(
                        "formula", "Khoản áp cho mọi người không có AMOUNT: không có số trên hợp đồng hay số nhập."));
            }
            UUID componentId = component.requireId();
            List<FormulaGraph.Version> graph = new ArrayList<>(graph(versions.active().stream()
                    .filter(other -> !sameStart(other, componentId, content.effectiveFrom()))
                    .toList()));
            graph.add(new FormulaGraph.Version(component.getCode(), content.effectiveFrom(), formula));
            FormulaGraph.problem(graph).ifPresent(problem -> violations.add(new FieldViolation("formula", problem)));
        } catch (FormulaException e) {
            violations.add(new FieldViolation("formula", e.problem()));
        }
    }

    private void checkTax(
            PayComponent component, PayComponentVersion.Content content, List<FieldViolation> violations) {
        TaxTreatment treatment = content.taxTreatment();
        if ((component.getKind() == PayComponentKind.EARNING) != (treatment != null)) {
            violations.add(
                    new FieldViolation("taxTreatment", "Khoản thu nhập phải chọn cách tính thuế; loại khác để trống."));
        }
        String param = content.exemptParam();
        BigDecimal amount = content.exemptAmount();
        int limits = (param == null ? 0 : 1) + (amount == null ? 0 : 1);
        if (limits != (treatment == TaxTreatment.EXEMPT_UP_TO ? 1 : 0)) {
            violations.add(new FieldViolation(
                    "exemptAmount",
                    "Miễn tới một mức thì cho đúng một trong hai: khóa tham số hoặc số tiền; cách khác thì để trống."));
        }
        if (amount != null
                && (amount.signum() <= 0
                        || amount.compareTo(MAX_AMOUNT) >= 0
                        || amount.stripTrailingZeros().scale() > 0)) {
            violations.add(new FieldViolation("exemptAmount", "Là số đồng nguyên lớn hơn 0."));
        }
        if (param != null) {
            if (param.startsWith(EXEMPT_PREFIX)) {
                // Thiếu tham số ở ngày hiệu lực thì báo ngay lúc khai, không đợi tới lúc tính lương.
                platform.legalParam(param, null, content.effectiveFrom());
            } else {
                violations.add(new FieldViolation("exemptParam", "Khóa tham số phải bắt đầu bằng " + EXEMPT_PREFIX));
            }
        }
    }

    private static boolean sameStart(PayComponentVersion version, UUID componentId, LocalDate from) {
        return version.getComponentId().equals(componentId)
                && version.content().effectiveFrom().equals(from);
    }

    private List<FormulaGraph.Version> graph(List<PayComponentVersion> active) {
        Map<UUID, String> codes =
                components.findAll().stream().collect(Collectors.toMap(PayComponent::requireId, PayComponent::getCode));
        return active.stream()
                .map(version -> new FormulaGraph.Version(
                        codes.getOrDefault(version.getComponentId(), ""),
                        version.content().effectiveFrom(),
                        Formula.parse(version.content().formula())))
                .toList();
    }

    private PayComponent saved(PayComponent component) {
        PayComponent saved = components.saveAndFlush(component);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private PayComponentVersion saved(PayComponentVersion version) {
        PayComponentVersion saved = versions.saveAndFlush(version);
        platform.notifyChange(TOPIC, saved.getComponentId());
        return saved;
    }

    private PayComponent find(UUID id) {
        return components.findById(id).orElseThrow(() -> notFound("khoản lương", id));
    }

    private static BusinessException invalid(List<FieldViolation> violations) {
        return new BusinessException(HrErrorCode.PAY_COMPONENT_INVALID, "Khoản lương không hợp lệ.", violations);
    }

    private static BusinessException notFound(String what, UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy " + what + " " + id);
    }
}
