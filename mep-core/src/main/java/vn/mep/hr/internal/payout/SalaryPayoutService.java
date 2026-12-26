package vn.mep.hr.internal.payout;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.hr.PayMethod;
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.hr.internal.payout.PayeeAccounts.PayeeAccount;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Đợt chi lương (ADR 0059): lập từ bảng lương đã ghi sổ, hủy khi chưa phiếu chi nào giữ, ghi nhận tiền ngân hàng trả lại. Dùng quyền của bảng lương;
 * mọi thao tác thấy số tiền từng người cần thêm quyền xem lương. Kiểm phạm vi theo pháp nhân.
 */
@Service
public class SalaryPayoutService {

    static final String TOPIC = "hr.salary_payout";

    private static final String UPDATE = "hr.payroll:update";
    private static final int MAX_VIOLATIONS = 200;

    private final SalaryPayoutRepository payouts;
    private final PayeeAccounts accounts;
    private final MasterDataApi masterData;
    private final PlatformApi platform;
    private final JdbcClient jdbc;

    SalaryPayoutService(
            SalaryPayoutRepository payouts,
            PayeeAccounts accounts,
            MasterDataApi masterData,
            PlatformApi platform,
            JdbcClient jdbc) {
        this.payouts = payouts;
        this.accounts = accounts;
        this.masterData = masterData;
        this.platform = platform;
        this.jdbc = jdbc;
    }

    private record PayrollRow(UUID orgUnitId, boolean payable) {}

    @PreAuthorize("hasAuthority('hr.payroll:read')")
    @Transactional(readOnly = true)
    public Page<SalaryPayout> page(
            @Nullable UUID payrollId,
            @Nullable UUID orgUnitId,
            SalaryPayout.@Nullable PayoutStatus status,
            Pageable pageable) {
        return payouts.search(payrollId, orgUnitId, status, pageable);
    }

    @PreAuthorize("hasAuthority('hr.payroll:read') and hasAuthority('hr.salary:read')")
    @Transactional(readOnly = true)
    public SalaryPayout get(UUID id) {
        return loaded(payouts.findById(id).orElseThrow(() -> notFound(id)));
    }

    /**
     * Lập đợt chi.
     *
     * @param employeeIds người được trả; trống là mọi người chưa nằm trong đợt nào: chuyển khoản lấy người có tài khoản đang dùng, tiền mặt lấy người
     *                    không có
     * @throws BusinessException {@code PAYOUT_INVALID}, {@code FORBIDDEN}
     */
    @PreAuthorize("hasAuthority('hr.payroll:update') and hasAuthority('hr.salary:read')")
    @Transactional
    public SalaryPayout create(
            UUID payrollId, PayMethod method, @Nullable List<UUID> employeeIds, @Nullable String note) {
        PayrollRow payroll = lockPayroll(payrollId);
        requireScope(payroll.orgUnitId());
        if (!payroll.payable()) {
            throw invalid(List.of(
                    new FieldViolation("payrollId", "Chỉ chi được bảng lương đã ghi sổ và chưa có phiếu đảo.")));
        }
        Map<UUID, BigDecimal> unpaid = unpaid(payrollId);
        Map<UUID, PayeeAccount> byEmployee = accounts.inUse(unpaid.keySet());
        List<UUID> chosen = employeeIds == null
                ? unpaid.keySet().stream()
                        .filter(id -> byEmployee.containsKey(id) == (method == PayMethod.BANK))
                        .toList()
                : employeeIds;
        List<FieldViolation> violations = new ArrayList<>();
        List<SalaryPayoutLine.Content> lines = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (int i = 0; i < chosen.size(); i++) {
            UUID employee = chosen.get(i);
            BigDecimal net = unpaid.get(employee);
            PayeeAccount account = method == PayMethod.BANK ? byEmployee.get(employee) : null;
            String problem = null;
            if (!seen.add(employee)) {
                problem = "Một người một lần.";
            } else if (net == null) {
                problem = "Không có trên bảng lương, thực nhận bằng 0 hoặc đã nằm trong đợt chi khác.";
            } else if (method == PayMethod.BANK && account == null) {
                problem = "Chưa có tài khoản nhận lương đang dùng.";
            } else {
                lines.add(new SalaryPayoutLine.Content(employee, net, account));
            }
            if (problem != null) {
                violations.add(new FieldViolation("employeeIds[" + i + "]", problem));
            }
        }
        if (violations.isEmpty() && lines.isEmpty()) {
            violations.add(new FieldViolation("employeeIds", "Không còn ai để trả theo cách này."));
        }
        if (!violations.isEmpty()) {
            throw invalid(violations);
        }
        return saved(new SalaryPayout(payroll.orgUnitId(), payrollId, method, note, lines));
    }

    /** Hủy đợt chi chưa trả; người trong đợt trở lại chờ trả. */
    @PreAuthorize("hasAuthority('hr.payroll:update') and hasAuthority('hr.salary:read')")
    @Transactional
    public SalaryPayout cancel(UUID id, long expectedVersion) {
        SalaryPayout payout = forChange(id, expectedVersion);
        if (payout.getStatus() != SalaryPayout.PayoutStatus.OPEN) {
            throw new BusinessException(
                    HrErrorCode.PAYABLE_NOT_OPEN,
                    "Chỉ hủy được đợt chi chưa có phiếu chi giữ; đang chờ duyệt thì kế toán trả phiếu chi về nháp trước.");
        }
        payout.cancel();
        return saved(payout);
    }

    /**
     * Ngân hàng trả lại tiền của một người: dòng thành {@code RETURNED} để lập đợt chi khác. Kế toán ghi nhận tiền bằng phiếu thu hoàn lương
     * (ADR 0067), nếu không số còn phải trả lệch với sổ cái.
     *
     * @throws BusinessException {@code PAYOUT_INVALID}, {@code PAYABLE_NOT_OPEN}, {@code CONFLICT}
     */
    @PreAuthorize("hasAuthority('hr.payroll:update') and hasAuthority('hr.salary:read')")
    @Transactional
    public SalaryPayout markReturned(UUID id, UUID lineId, long expectedVersion, LocalDate returnedOn, String reason) {
        SalaryPayout payout = forChange(id, expectedVersion);
        LocalDate paidOn = payout.getPaidOn();
        SalaryPayoutLine line = payout.sortedLines().stream()
                .filter(candidate -> lineId.equals(candidate.getId()))
                .findFirst()
                .orElseThrow(() ->
                        new BusinessException(CommonErrorCode.NOT_FOUND, "Đợt chi " + id + " không có dòng " + lineId));
        if (paidOn == null
                || payout.getMethod() != PayMethod.BANK
                || line.getStatus() != SalaryPayoutLine.PayoutLineStatus.ACTIVE) {
            throw new BusinessException(
                    HrErrorCode.PAYABLE_NOT_OPEN, "Chỉ ghi trả lại cho dòng chuyển khoản đã trả và chưa bị trả lại.");
        }
        if (returnedOn.isBefore(paidOn)) {
            throw invalid(List.of(new FieldViolation("returnedOn", "Ngày trả lại không trước ngày chi.")));
        }
        line.markReturned(returnedOn, reason);
        return saved(payout);
    }

    private PayrollRow lockPayroll(UUID payrollId) {
        return jdbc.sql("""
                        select org_unit_id, status = 'POSTED' and reversal_of_id is null
                            and not exists (select 1 from hr.payroll r where r.reversal_of_id = p.id) as payable
                        from hr.payroll p where p.id = :id for update of p
                        """)
                .param("id", payrollId)
                .query((rs, n) -> new PayrollRow(rs.getObject("org_unit_id", UUID.class), rs.getBoolean("payable")))
                .optional()
                .orElseThrow(() ->
                        new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy bảng lương " + payrollId));
    }

    /** Thực nhận của người chưa nằm trong đợt chi còn hiệu lực, theo mã nhân viên. */
    private Map<UUID, BigDecimal> unpaid(UUID payrollId) {
        Map<UUID, BigDecimal> unpaid = new LinkedHashMap<>();
        jdbc.sql("""
                        select s.employee_id, s.net
                        from hr.payslip s join hr.employee e on e.id = s.employee_id
                        where s.payroll_id = :payroll and s.net > 0
                          and not exists (select 1 from hr.salary_payout_line l
                                          where l.payroll_id = s.payroll_id and l.employee_id = s.employee_id
                                            and l.status = 'ACTIVE')
                        order by lower(e.code)
                        """).param("payroll", payrollId).query(rs -> {
            unpaid.put(rs.getObject("employee_id", UUID.class), rs.getBigDecimal("net"));
        });
        return unpaid;
    }

    private SalaryPayout forChange(UUID id, long expectedVersion) {
        SalaryPayout payout = payouts.findForChange(id).orElseThrow(() -> notFound(id));
        requireScope(payout.getOrgUnitId());
        // Khóa nạp đã tăng phiên bản một lần.
        ETags.requireVersion(payout, expectedVersion + 1);
        return payout;
    }

    private void requireScope(UUID orgUnitId) {
        masterData.requireWriteScope(UPDATE, orgUnitId, "đợt chi lương của pháp nhân này");
    }

    private SalaryPayout saved(SalaryPayout payout) {
        SalaryPayout saved = payouts.saveAndFlush(payout);
        platform.notifyChange(TOPIC, saved.requireId());
        return loaded(saved);
    }

    private static SalaryPayout loaded(SalaryPayout payout) {
        payout.sortedLines();
        return payout;
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy đợt chi lương " + id);
    }

    private static BusinessException invalid(List<FieldViolation> violations) {
        return new BusinessException(
                HrErrorCode.PAYOUT_INVALID,
                "Đợt chi lương không hợp lệ.",
                violations.stream().limit(MAX_VIOLATIONS).toList());
    }
}
