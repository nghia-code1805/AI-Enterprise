package vn.mep.hr.internal.contract;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.hr.internal.contract.ContractComponent.Allowance;
import vn.mep.hr.internal.paycomponent.PayComponents;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.OrgUnitDirectory;

/**
 * Hợp đồng lao động (ADR 0056): xem {@code hr.contract:read}, lập, sửa, trình {@code :create}, duyệt, trả về {@code :approve}; hai quyền ghi
 * cần đăng nhập hai lớp và kiểm phạm vi theo pháp nhân của hợp đồng. Mức lương chỉ hiện với người giữ {@code hr.salary:read}
 * ({@link #wageVisible}).
 * <p>
 * Dãy hợp đồng của một nhân viên được xét lúc trình và mỗi lần duyệt, dưới khóa dòng nhân viên (luôn khóa nhân viên trước chứng từ).
 */
@Service
public class ContractService {

    static final String TOPIC = "hr.contract";
    private static final String CREATE = "hr.contract:create";
    private static final String APPROVE = "hr.contract:approve";

    private final ContractRepository contracts;
    private final DocumentLifecycle lifecycle;
    private final MasterDataApi masterData;
    private final OrgUnitDirectory orgUnits;
    private final JdbcClient jdbc;
    private final PlatformApi platform;
    private final MinimumWage minimumWage;
    private final PayComponents payComponents;

    ContractService(
            ContractRepository contracts,
            DocumentLifecycle lifecycle,
            MasterDataApi masterData,
            OrgUnitDirectory orgUnits,
            JdbcClient jdbc,
            PlatformApi platform,
            MinimumWage minimumWage,
            PayComponents payComponents) {
        this.contracts = contracts;
        this.lifecycle = lifecycle;
        this.masterData = masterData;
        this.orgUnits = orgUnits;
        this.jdbc = jdbc;
        this.platform = platform;
        this.minimumWage = minimumWage;
        this.payComponents = payComponents;
    }

    /**
     * Nội dung khi lập hoặc sửa; có {@code baseContractId} là phụ lục.
     *
     * @param allowances phụ cấp cố định, thay cả bộ; {@code null} là không nói tới: khi sửa thì giữ nguyên, khi lập thì không có phụ cấp
     */
    public record ContractInput(
            UUID orgUnitId,
            LocalDate docDate,
            UUID employeeId,
            @Nullable UUID baseContractId,
            Contract.Terms terms,
            @Nullable List<Allowance> allowances) {}

    /** Một hợp đồng của lần trình hoặc duyệt nhiều bản, kèm phiên bản người dùng đã xem. */
    public record BatchItem(UUID id, long version) {}

    private record EmployeeRow(
            UUID id, boolean active, @Nullable LocalDate leaveDate) {}

    /** Người gọi hiện tại xem được mức lương; không có người dùng (worker) thì có. */
    static boolean wageVisible() {
        return CurrentUser.current()
                .map(user -> user.hasPermission("hr.salary:read"))
                .orElse(true);
    }

    @PreAuthorize("hasAuthority('hr.contract:read')")
    @Transactional(readOnly = true)
    public Page<Contract> page(
            @Nullable UUID employeeId, @Nullable UUID orgUnitId, @Nullable DocumentStatus status, Pageable pageable) {
        return contracts.search(employeeId, orgUnitId, status, pageable).map(ContractService::loaded);
    }

    @PreAuthorize("hasAuthority('hr.contract:read')")
    @Transactional(readOnly = true)
    public Contract get(UUID id) {
        return loaded(find(id));
    }

    /** Bản có hiệu lực ở {@code date}; rỗng khi chưa có hợp đồng, hợp đồng đã hết hạn hoặc người đó đã nghỉ. */
    @PreAuthorize("hasAuthority('hr.contract:read')")
    @Transactional(readOnly = true)
    public Optional<Contract> effective(UUID employeeId, LocalDate date) {
        LocalDate leaveDate = employee(employeeId, false)
                .orElseThrow(() ->
                        new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy nhân viên " + employeeId))
                .leaveDate();
        if (leaveDate != null && date.isAfter(leaveDate)) {
            return Optional.empty();
        }
        return contracts
                .latestOn(employeeId, date)
                .filter(contract -> contract.covers(date))
                .map(ContractService::loaded);
    }

    /** @throws BusinessException {@code CONTRACT_INVALID}, {@code FORBIDDEN} */
    @PreAuthorize("hasAuthority('hr.contract:create')")
    @Transactional
    public Contract create(ContractInput input) {
        requireValid(violations(input));
        requireScope(CREATE, input.orgUnitId());
        List<Allowance> allowances = input.allowances();
        return saved(new Contract(
                input.orgUnitId(),
                input.docDate(),
                input.employeeId(),
                input.baseContractId(),
                input.terms(),
                allowances == null ? List.of() : allowances));
    }

    /** @throws BusinessException {@code CONTRACT_INVALID}, {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE}, {@code FORBIDDEN} */
    @PreAuthorize("hasAuthority('hr.contract:create')")
    @Transactional
    public Contract update(UUID id, long expectedVersion, ContractInput input) {
        Contract contract = contracts.findForLineEdit(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, contract.getOrgUnitId());
        ETags.requireVersion(contract, expectedVersion + 1);
        requireDraft(contract);
        List<Allowance> given = input.allowances();
        List<Allowance> allowances = given == null ? contract.allowances() : given;
        requireValid(violations(new ContractInput(
                input.orgUnitId(),
                input.docDate(),
                input.employeeId(),
                input.baseContractId(),
                input.terms(),
                allowances)));
        requireScope(CREATE, input.orgUnitId());
        contract.change(
                input.orgUnitId(),
                input.docDate(),
                input.employeeId(),
                input.baseContractId(),
                input.terms(),
                allowances);
        return saved(contract);
    }

    @PreAuthorize("hasAuthority('hr.contract:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        Contract contract = find(id);
        requireScope(CREATE, contract.getOrgUnitId());
        ETags.requireVersion(contract, expectedVersion);
        requireDraft(contract);
        contracts.delete(contract);
        contracts.flush();
        platform.notifyChange(TOPIC, id);
    }

    /** @throws BusinessException {@code CONTRACT_INVALID}, lỗi của khung chứng từ */
    @PreAuthorize("hasAuthority('hr.contract:create')")
    @Transactional
    public Contract submit(UUID id, @Nullable String comment) {
        Contract contract = find(id);
        requireScope(CREATE, contract.getOrgUnitId());
        requireFits(contract);
        lifecycle.submit(contract, comment);
        return saved(contract);
    }

    /** Người lập không tự duyệt. */
    @PreAuthorize("hasAuthority('hr.contract:approve')")
    @Transactional
    public Contract approve(UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        return approved(find(id), expectedVersion, comment, exceptionReason);
    }

    @PreAuthorize("hasAuthority('hr.contract:approve')")
    @Transactional
    public Contract returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        Contract contract = find(id);
        requireScope(APPROVE, contract.getOrgUnitId());
        ETags.requireVersion(contract, expectedVersion);
        lifecycle.returnToDraft(contract, comment);
        return saved(contract);
    }

    /** Trình nhiều hợp đồng trong một transaction (hợp đồng đầu kỳ nhập bằng tệp); một bản hỏng là không bản nào được trình. */
    @PreAuthorize("hasAuthority('hr.contract:create')")
    @Transactional
    public List<Contract> submitBatch(List<BatchItem> items, @Nullable String comment) {
        return eachOf(items, contract -> {
            requireScope(CREATE, contract.getOrgUnitId());
            requireFits(contract);
            lifecycle.submit(contract, comment);
            saved(contract);
        });
    }

    /** Duyệt nhiều hợp đồng trong một transaction; mỗi bản vẫn qua đủ kiểm tra của lần duyệt lẻ, một bản hỏng là không bản nào được duyệt. */
    @PreAuthorize("hasAuthority('hr.contract:approve')")
    @Transactional
    public List<Contract> approveBatch(List<BatchItem> items, @Nullable String comment) {
        return eachOf(
                items,
                contract ->
                        approved(contract, Objects.requireNonNull(contract.getVersion(), "version"), comment, null));
    }

    @PreAuthorize("hasAuthority('hr.contract:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(find(id));
    }

    /** Cảnh báo về mức lương, không chặn trình hay duyệt; nói về lương nên cần cả quyền xem lương. */
    @PreAuthorize("hasAuthority('hr.contract:read') and hasAuthority('hr.salary:read')")
    @Transactional(readOnly = true)
    public List<String> warnings(UUID id) {
        return minimumWage.warnings(find(id));
    }

    /** Lỗi của nội dung, chưa xét dãy hợp đồng đã duyệt (xét lúc trình và duyệt). */
    List<FieldViolation> violations(ContractInput input) {
        List<FieldViolation> violations = new ArrayList<>();
        UUID unit = input.orgUnitId();
        boolean legalEntity = orgUnits.existsActive(unit)
                && masterData
                        .legalEntityOf(unit)
                        .filter(entity -> entity.orgUnitId().equals(unit))
                        .isPresent();
        if (!legalEntity) {
            violations.add(new FieldViolation("orgUnitId", "Chọn một pháp nhân đang dùng."));
        }
        if (employee(input.employeeId(), false).isEmpty()) {
            violations.add(new FieldViolation("employeeId", "Không có nhân viên này."));
        }
        LocalDate startedOn = input.terms().effectiveFrom();
        UUID baseId = input.baseContractId();
        if (baseId != null) {
            Contract base = contracts.findById(baseId).orElse(null);
            if (base == null
                    || base.getKind() != ContractKind.NEW
                    || base.getStatus() != DocumentStatus.APPROVED
                    || !base.getEmployeeId().equals(input.employeeId())
                    || !base.getOrgUnitId().equals(unit)) {
                violations.add(new FieldViolation(
                        "baseContractId",
                        "Hợp đồng gốc phải là hợp đồng mới đã duyệt của chính nhân viên và pháp nhân này."));
            } else {
                startedOn = base.getEffectiveFrom();
                if (!input.terms().effectiveFrom().isAfter(startedOn)) {
                    violations.add(new FieldViolation(
                            "effectiveFrom", "Phụ lục phải hiệu lực sau ngày hiệu lực của hợp đồng gốc."));
                }
            }
        }
        violations.addAll(ContractRules.ofTerms(input.terms(), startedOn));
        List<Allowance> allowances = input.allowances();
        if (allowances != null) {
            violations.addAll(ofAllowances(allowances, input.terms().effectiveFrom()));
        } else if (baseId != null
                && contracts
                        .latestOn(input.employeeId(), input.terms().effectiveFrom())
                        .filter(current -> !current.allowances().isEmpty())
                        .isPresent()) {
            violations.add(
                    new FieldViolation(
                            "allowances",
                            "Hợp đồng đang hiệu lực có phụ cấp: phụ lục phải nêu đủ phụ cấp, hoặc gửi danh sách rỗng để bỏ hết."));
        }
        return violations;
    }

    private List<FieldViolation> ofAllowances(List<Allowance> allowances, LocalDate effectiveFrom) {
        if (allowances.isEmpty()) {
            return List.of();
        }
        Set<UUID> allowed = payComponents.allowedOnContract(effectiveFrom);
        Set<UUID> seen = new HashSet<>();
        List<FieldViolation> violations = new ArrayList<>();
        for (int i = 0; i < allowances.size(); i++) {
            UUID componentId = allowances.get(i).componentId();
            if (!allowed.contains(componentId)) {
                violations.add(new FieldViolation(
                        "allowances[" + i + "].componentId",
                        "Chọn khoản lương loại CONTRACT có phiên bản đang dùng ở ngày " + effectiveFrom + "."));
            } else if (!seen.add(componentId)) {
                violations.add(new FieldViolation("allowances[" + i + "].componentId", "Khoản này đã có ở dòng trên."));
            }
        }
        return violations;
    }

    private Contract approved(
            Contract contract, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        requireScope(APPROVE, contract.getOrgUnitId());
        ETags.requireVersion(contract, expectedVersion);
        requireFits(contract);
        lifecycle.approve(contract, comment, exceptionReason);
        return saved(contract);
    }

    /** Khóa nhân viên rồi xét hợp đồng với nhân viên và với các bản đã duyệt. */
    private void requireFits(Contract contract) {
        List<FieldViolation> violations = new ArrayList<>();
        EmployeeRow employee = employee(contract.getEmployeeId(), true).orElseThrow();
        if (!employee.active()) {
            violations.add(new FieldViolation("employeeId", "Nhân viên đã nghỉ việc."));
        } else if (employee.leaveDate() != null && contract.getEffectiveFrom().isAfter(employee.leaveDate())) {
            violations.add(new FieldViolation("effectiveFrom", "Hợp đồng hiệu lực sau ngày nghỉ việc của nhân viên."));
        }
        violations.addAll(ofAllowances(contract.allowances(), contract.getEffectiveFrom()));
        violations.addAll(ContractRules.ofTimeline(contract, contracts.approvedOf(contract.getEmployeeId())));
        requireValid(violations);
    }

    private List<Contract> eachOf(List<BatchItem> items, Consumer<Contract> action) {
        Set<UUID> seen = new HashSet<>();
        List<Contract> found = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            BatchItem item = items.get(i);
            if (!seen.add(item.id())) {
                throw new BusinessException(
                        CommonErrorCode.VALIDATION,
                        "Danh sách có hợp đồng lặp lại.",
                        List.of(new FieldViolation("items[" + i + "].id", "Hợp đồng đã có ở dòng trên.")));
            }
            Contract contract = find(item.id());
            ETags.requireVersion(contract, item.version());
            found.add(contract);
        }
        // Khóa mọi nhân viên theo một thứ tự trước khi đụng chứng từ, để hai lần chạy đồng thời không khóa chéo nhau.
        found.stream().map(Contract::getEmployeeId).distinct().sorted().forEach(id -> employee(id, true));
        found.stream()
                .sorted(Comparator.comparing(Contract::getEffectiveFrom))
                .forEach(contract -> runNamed(contract, found.indexOf(contract), action));
        return found;
    }

    /** Lỗi của một bản trong danh sách nêu vị trí của nó, để người dùng biết sửa bản nào. */
    private static void runNamed(Contract contract, int index, Consumer<Contract> action) {
        try {
            action.accept(contract);
        } catch (BusinessException e) {
            throw new BusinessException(
                    e.errorCode(),
                    "Hợp đồng thứ " + (index + 1) + " trong danh sách: " + e.detail(),
                    e.violations().stream()
                            .map(v -> new FieldViolation("items[" + index + "]." + v.field(), v.message()))
                            .toList());
        }
    }

    private Optional<EmployeeRow> employee(UUID id, boolean lock) {
        return jdbc.sql("select id, status, leave_date from hr.employee where id = :id" + (lock ? " for update" : ""))
                .param("id", id)
                .query((rs, n) -> new EmployeeRow(
                        rs.getObject("id", UUID.class),
                        "ACTIVE".equals(rs.getString("status")),
                        rs.getObject("leave_date", LocalDate.class)))
                .optional();
    }

    private void requireScope(String permission, UUID orgUnitId) {
        masterData.requireWriteScope(permission, orgUnitId, "hợp đồng của pháp nhân này");
    }

    private Contract saved(Contract contract) {
        Contract saved = contracts.saveAndFlush(contract);
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    /** Nạp phụ cấp trong transaction, vì controller đọc sau khi transaction đã đóng. */
    private static Contract loaded(Contract contract) {
        contract.allowances();
        return contract;
    }

    private Contract find(UUID id) {
        return contracts.findById(id).orElseThrow(() -> notFound(id));
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy hợp đồng " + id);
    }

    private static void requireDraft(Contract contract) {
        if (contract.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE,
                    "Chỉ sửa, xóa được hợp đồng còn nháp; đổi điều khoản đã duyệt thì lập phụ lục.");
        }
    }

    private static void requireValid(List<FieldViolation> violations) {
        if (!violations.isEmpty()) {
            throw new BusinessException(HrErrorCode.CONTRACT_INVALID, "Hợp đồng không hợp lệ.", violations);
        }
    }
}
