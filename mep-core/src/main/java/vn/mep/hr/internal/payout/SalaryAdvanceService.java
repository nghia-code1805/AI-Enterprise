package vn.mep.hr.internal.payout;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.PayMethod;
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.hr.internal.StaffDirectory;
import vn.mep.hr.internal.StaffDirectory.Staff;
import vn.mep.hr.internal.contract.ContractTimeline;
import vn.mep.hr.internal.contract.ContractTimeline.Segment;
import vn.mep.masterdata.LegalEntityInfo;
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
 * Tạm ứng lương (ADR 0059): lập, sửa, trình ({@code hr.salary-advance:create}), duyệt, trả về ({@code :approve}), xem ({@code :read}). Kiểm phạm
 * vi theo pháp nhân. Duyệt xong thì chờ phiếu chi; số tiền từng người chỉ hiện với quyền xem lương.
 */
@Service
public class SalaryAdvanceService {

    static final String TOPIC = "hr.salary_advance";

    private static final String CREATE = "hr.salary-advance:create";
    private static final String APPROVE = "hr.salary-advance:approve";
    private static final int MAX_VIOLATIONS = 200;
    private static final int MIN_REASON = 10;
    private static final int MAX_REASON = 500;
    private static final BigDecimal MAX_AMOUNT = BigDecimal.TEN.pow(15);

    private final SalaryAdvanceRepository advances;
    private final StaffDirectory staff;
    private final ContractTimeline contracts;
    private final PayeeAccounts accounts;
    private final DocumentLifecycle lifecycle;
    private final MasterDataApi masterData;
    private final OrgUnitDirectory orgUnits;
    private final PlatformApi platform;
    private final Clock clock;

    SalaryAdvanceService(
            SalaryAdvanceRepository advances,
            StaffDirectory staff,
            ContractTimeline contracts,
            PayeeAccounts accounts,
            DocumentLifecycle lifecycle,
            MasterDataApi masterData,
            OrgUnitDirectory orgUnits,
            PlatformApi platform,
            Clock clock) {
        this.advances = advances;
        this.staff = staff;
        this.contracts = contracts;
        this.accounts = accounts;
        this.lifecycle = lifecycle;
        this.masterData = masterData;
        this.orgUnits = orgUnits;
        this.platform = platform;
        this.clock = clock;
    }

    @PreAuthorize("hasAuthority('hr.salary-advance:read')")
    @Transactional(readOnly = true)
    public Page<SalaryAdvance> page(
            LocalDate from,
            LocalDate to,
            @Nullable UUID orgUnitId,
            @Nullable DocumentStatus status,
            Pageable pageable) {
        return advances.search(from, to, orgUnitId, status, pageable).map(SalaryAdvanceService::loaded);
    }

    @PreAuthorize("hasAuthority('hr.salary-advance:read')")
    @Transactional(readOnly = true)
    public SalaryAdvance get(UUID id) {
        return loaded(find(id));
    }

    /** @throws BusinessException {@code ADVANCE_INVALID}, {@code FORBIDDEN} */
    @PreAuthorize("hasAuthority('hr.salary-advance:create')")
    @Transactional
    public SalaryAdvance create(SalaryAdvance.Header header, List<SalaryAdvanceLine.Content> lines) {
        requireScope(CREATE, header.orgUnitId());
        requireValid(header, lines);
        SalaryAdvance advance = new SalaryAdvance(header);
        advance.replaceLines(lines);
        return saved(advance);
    }

    /** @throws BusinessException như {@link #create}; {@code CONFLICT}, {@code DOCUMENT_INVALID_STATE} */
    @PreAuthorize("hasAuthority('hr.salary-advance:create')")
    @Transactional
    public SalaryAdvance update(
            UUID id, long expectedVersion, SalaryAdvance.Header header, List<SalaryAdvanceLine.Content> lines) {
        SalaryAdvance advance = advances.findForLineEdit(id).orElseThrow(() -> notFound(id));
        requireScope(CREATE, advance.getOrgUnitId());
        requireScope(CREATE, header.orgUnitId());
        // Khóa nạp đã tăng phiên bản một lần.
        ETags.requireVersion(advance, expectedVersion + 1);
        requireDraft(advance);
        requireValid(header, lines);
        advance.change(header);
        advance.replaceLines(lines);
        return saved(advance);
    }

    @PreAuthorize("hasAuthority('hr.salary-advance:create')")
    @Transactional
    public void delete(UUID id, long expectedVersion) {
        SalaryAdvance advance = find(id);
        requireScope(CREATE, advance.getOrgUnitId());
        ETags.requireVersion(advance, expectedVersion);
        requireDraft(advance);
        advances.delete(advance);
        advances.flush();
        platform.notifyChange(TOPIC, id);
    }

    /** Kiểm lại người nhận; trả qua ngân hàng thì ai cũng phải có tài khoản nhận lương đang dùng. */
    @PreAuthorize("hasAuthority('hr.salary-advance:create')")
    @Transactional
    public SalaryAdvance submit(UUID id, @Nullable String comment) {
        SalaryAdvance advance = find(id);
        requireScope(CREATE, advance.getOrgUnitId());
        List<SalaryAdvanceLine.Content> lines =
                advance.sortedLines().stream().map(SalaryAdvanceLine::content).toList();
        requireValid(
                new SalaryAdvance.Header(
                        advance.getOrgUnitId(), advance.getDocDate(), advance.getMethod(), advance.getNote()),
                lines);
        if (advance.getMethod() == PayMethod.BANK) {
            Set<UUID> withAccount = accounts.inUse(lines.stream()
                            .map(SalaryAdvanceLine.Content::employeeId)
                            .toList())
                    .keySet();
            List<FieldViolation> missing = new ArrayList<>();
            for (int i = 0; i < lines.size(); i++) {
                if (!withAccount.contains(lines.get(i).employeeId())) {
                    missing.add(new FieldViolation(
                            "lines[" + i + "].employeeId", "Chưa có tài khoản nhận lương đang dùng."));
                }
            }
            requireNone(missing);
        }
        lifecycle.submit(advance, comment);
        return saved(advance);
    }

    @PreAuthorize("hasAuthority('hr.salary-advance:approve')")
    @Transactional
    public SalaryAdvance approve(
            UUID id, long expectedVersion, @Nullable String comment, @Nullable String exceptionReason) {
        SalaryAdvance advance = find(id);
        requireScope(APPROVE, advance.getOrgUnitId());
        ETags.requireVersion(advance, expectedVersion);
        lifecycle.approve(advance, comment, exceptionReason);
        return saved(advance);
    }

    @PreAuthorize("hasAuthority('hr.salary-advance:approve')")
    @Transactional
    public SalaryAdvance returnToDraft(UUID id, long expectedVersion, @Nullable String comment) {
        SalaryAdvance advance = find(id);
        requireScope(APPROVE, advance.getOrgUnitId());
        ETags.requireVersion(advance, expectedVersion);
        lifecycle.returnToDraft(advance, comment);
        return saved(advance);
    }

    /**
     * Hủy tạm ứng đã duyệt mà chưa chi (ADR 0067): chưa có tiền ra nên không cần duyệt lại. Chứng từ và số của nó giữ nguyên.
     *
     * @throws BusinessException {@code VALIDATION}, {@code CONFLICT}, {@code PAYABLE_NOT_OPEN} khi chưa duyệt, đã hủy, đã chi hoặc phiếu
     *     chi đang giữ
     */
    @PreAuthorize("hasAuthority('hr.salary-advance:approve')")
    @Transactional
    public SalaryAdvance cancel(UUID id, long expectedVersion, @Nullable String reason) {
        String text = reason == null ? "" : reason.strip();
        if (text.length() < MIN_REASON || text.length() > MAX_REASON) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Yêu cầu hủy tạm ứng không hợp lệ.",
                    List.of(new FieldViolation(
                            "reason", "Lý do hủy dài từ " + MIN_REASON + " đến " + MAX_REASON + " ký tự.")));
        }
        SalaryAdvance advance = advances.findForUpdate(id).orElseThrow(() -> notFound(id));
        requireScope(APPROVE, advance.getOrgUnitId());
        ETags.requireVersion(advance, expectedVersion);
        if (advance.getStatus() != DocumentStatus.APPROVED
                || advance.getCancelledOn() != null
                || advance.getPaymentId() != null) {
            throw new BusinessException(
                    HrErrorCode.PAYABLE_NOT_OPEN,
                    "Chỉ hủy được tạm ứng đã duyệt, chưa chi và không phiếu chi nào đang giữ. Đã chi thì đảo phiếu chi.");
        }
        advance.cancel(LocalDate.now(clock), CurrentUser.require().userId(), text);
        return saved(advance);
    }

    @PreAuthorize("hasAuthority('hr.salary-advance:read')")
    @Transactional(readOnly = true)
    public List<DocumentHistoryEntry> history(UUID id) {
        return lifecycle.history(find(id));
    }

    private void requireValid(SalaryAdvance.Header header, List<SalaryAdvanceLine.Content> lines) {
        List<FieldViolation> violations = new ArrayList<>();
        if (!orgUnits.existsActive(header.orgUnitId()) || !isLegalEntity(header.orgUnitId())) {
            violations.add(new FieldViolation("orgUnitId", "Tạm ứng lập cho một pháp nhân đang dùng."));
        }
        if (lines.isEmpty()) {
            violations.add(new FieldViolation("lines", "Cần ít nhất một người."));
        }
        Map<UUID, Staff> people = staff.of(
                lines.stream().map(SalaryAdvanceLine.Content::employeeId).toList());
        Map<UUID, List<Segment>> segments = contracts.inMonth(YearMonth.from(header.docDate()));
        Set<UUID> seen = new HashSet<>();
        for (int i = 0; i < lines.size(); i++) {
            SalaryAdvanceLine.Content line = lines.get(i);
            String employee = "lines[" + i + "].employeeId";
            Staff person = people.get(line.employeeId());
            if (person == null || !person.employedOn(header.docDate())) {
                violations.add(new FieldViolation(employee, "Không có người này đang làm việc ở ngày tạm ứng."));
            } else if (!belongs(person, segments.get(person.id()), header.orgUnitId())) {
                violations.add(new FieldViolation(employee, "Người này thuộc pháp nhân khác."));
            }
            if (!seen.add(line.employeeId())) {
                violations.add(new FieldViolation(employee, "Một người một dòng."));
            }
            BigDecimal amount = line.amount();
            if (amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 0 || amount.compareTo(MAX_AMOUNT) >= 0) {
                violations.add(new FieldViolation(
                        "lines[" + i + "].amount", "Số tiền là số nguyên đồng lớn hơn 0, dưới 16 chữ số."));
            }
        }
        requireNone(violations);
    }

    /** Cùng cách xếp người vào bảng lương: theo pháp nhân ký hợp đồng, chưa có hợp đồng thì theo đơn vị. */
    private boolean belongs(Staff person, @Nullable List<Segment> segments, UUID legalEntity) {
        if (segments != null) {
            return segments.stream().anyMatch(segment -> segment.orgUnitId().equals(legalEntity));
        }
        return masterData
                .legalEntityOf(person.orgUnitId())
                .map(LegalEntityInfo::orgUnitId)
                .filter(legalEntity::equals)
                .isPresent();
    }

    private boolean isLegalEntity(UUID orgUnitId) {
        return masterData
                .legalEntityOf(orgUnitId)
                .map(LegalEntityInfo::orgUnitId)
                .filter(orgUnitId::equals)
                .isPresent();
    }

    private static void requireNone(List<FieldViolation> violations) {
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    HrErrorCode.ADVANCE_INVALID,
                    "Tạm ứng lương không hợp lệ.",
                    violations.stream().limit(MAX_VIOLATIONS).toList());
        }
    }

    private void requireScope(String permission, UUID orgUnitId) {
        masterData.requireWriteScope(permission, orgUnitId, "tạm ứng lương của pháp nhân này");
    }

    private static void requireDraft(SalaryAdvance advance) {
        if (advance.getStatus() != DocumentStatus.DRAFT) {
            throw new BusinessException(
                    DocumentErrorCode.DOCUMENT_INVALID_STATE, "Chỉ sửa, xóa được tạm ứng còn nháp.");
        }
    }

    private SalaryAdvance find(UUID id) {
        return advances.findById(id).orElseThrow(() -> notFound(id));
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy tạm ứng lương " + id);
    }

    private static SalaryAdvance loaded(SalaryAdvance advance) {
        advance.sortedLines();
        return advance;
    }

    private SalaryAdvance saved(SalaryAdvance advance) {
        SalaryAdvance saved = advances.saveAndFlush(advance);
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }
}
