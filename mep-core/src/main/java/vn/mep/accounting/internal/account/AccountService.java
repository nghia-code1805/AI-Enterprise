package vn.mep.accounting.internal.account;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.TenantContext;

/**
 * Tài khoản kế toán chi tiết của tenant (ADR 0029); quyền {@code accounting.account:*} kiểm ở đây. Số hiệu duy nhất trong tenant và
 * không trùng danh mục TT99: kiểm dưới khóa advisory theo tenant để hai request đồng thời không cùng thấy "chưa có số hiệu này".
 */
@Service
public class AccountService {

    private static final String TOPIC = "acc.account";
    private static final String LOCK = "acc.account";

    private final AccountRepository accounts;
    private final JdbcClient jdbc;
    private final PlatformApi platform;
    private final Clock clock;

    AccountService(AccountRepository accounts, JdbcClient jdbc, PlatformApi platform, Clock clock) {
        this.accounts = accounts;
        this.jdbc = jdbc;
        this.platform = platform;
        this.clock = clock;
    }

    @PreAuthorize("hasAuthority('accounting.account:read')")
    @Transactional(readOnly = true)
    public Page<Account> page(@Nullable String systemCode, Pageable pageable) {
        return systemCode == null ? accounts.findAll(pageable) : accounts.findBySystemCode(systemCode, pageable);
    }

    @PreAuthorize("hasAuthority('accounting.account:read')")
    @Transactional(readOnly = true)
    public Account get(UUID id) {
        return accounts.findById(id).orElseThrow(() -> notFound(id));
    }

    /**
     * Mở tài khoản chi tiết dưới tài khoản cấp 1 {@code systemCode} của danh mục (và dưới tài khoản chi tiết {@code parentId} nếu có).
     *
     * @throws BusinessException {@code VALIDATION} khi số hiệu không nối tiếp số hiệu cấp 1; {@code SYSTEM_ACCOUNT_INVALID},
     *     {@code PARENT_INVALID}, {@code CODE_TAKEN}
     */
    @PreAuthorize("hasAuthority('accounting.account:create')")
    @Transactional
    public Account create(String code, String name, String systemCode, @Nullable UUID parentId) {
        requireExtends(code, systemCode, "tài khoản cấp 1");
        lock();
        var system = jdbc.sql("select account_level, effective_to from acc.system_account where code = :code")
                .param("code", systemCode)
                .query((rs, row) ->
                        new SystemRow(rs.getInt("account_level"), rs.getObject("effective_to", LocalDate.class)))
                .optional()
                .orElse(null);
        if (system == null || system.level() != 1) {
            throw new BusinessException(
                    AccountingErrorCode.SYSTEM_ACCOUNT_INVALID,
                    "Tài khoản cấp 1 \"" + systemCode + "\" không có trong danh mục TT99");
        }
        if (system.effectiveTo() != null && system.effectiveTo().isBefore(LocalDate.now(clock))) {
            throw new BusinessException(
                    AccountingErrorCode.SYSTEM_ACCOUNT_INVALID,
                    "Tài khoản cấp 1 \"" + systemCode + "\" đã hết hiệu lực từ ngày " + system.effectiveTo());
        }
        if (parentId != null) {
            Account parent = accounts.findForShare(parentId)
                    .orElseThrow(() -> new BusinessException(
                            AccountingErrorCode.PARENT_INVALID, "Không tìm thấy tài khoản cha " + parentId));
            requireUsableParent(parent, code, systemCode);
        }
        requireCodeFree(code);
        Account saved = accounts.saveAndFlush(new Account(code, name, systemCode, parentId));
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    /**
     * Đổi tên, ngừng dùng hoặc bật lại. Ngừng dùng đi từ dưới lên; bật lại cần tài khoản cha đang dùng.
     *
     * @throws BusinessException {@code HAS_ACTIVE_CHILDREN}, {@code PARENT_INVALID}, hoặc 409 khi {@code expectedVersion} lệch
     */
    @PreAuthorize("hasAuthority('accounting.account:update')")
    @Transactional
    public Account update(UUID id, long expectedVersion, String name, AccountStatus status) {
        Account account = accounts.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(account, expectedVersion);
        if (status == AccountStatus.INACTIVE && account.getStatus() == AccountStatus.ACTIVE) {
            if (accounts.countByParentIdAndStatus(id, AccountStatus.ACTIVE) > 0) {
                throw new BusinessException(
                        AccountingErrorCode.HAS_ACTIVE_CHILDREN,
                        "Tài khoản \"" + account.getCode() + "\" còn tài khoản con đang dùng; ngừng dùng chúng trước");
            }
        } else if (status == AccountStatus.ACTIVE && account.getStatus() == AccountStatus.INACTIVE) {
            UUID parentId = account.getParentId();
            if (parentId != null) {
                Account parent = accounts.findForShare(parentId).orElseThrow(() -> notFound(parentId));
                if (parent.getStatus() != AccountStatus.ACTIVE) {
                    throw new BusinessException(
                            AccountingErrorCode.PARENT_INVALID,
                            "Tài khoản cha \"" + parent.getCode() + "\" đã ngừng dùng; bật lại tài khoản cha trước");
                }
            }
        }
        account.update(name, status);
        Account saved = accounts.saveAndFlush(account);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    private record SystemRow(int level, @Nullable LocalDate effectiveTo) {}

    private void requireUsableParent(Account parent, String code, String systemCode) {
        if (parent.getStatus() != AccountStatus.ACTIVE) {
            throw new BusinessException(
                    AccountingErrorCode.PARENT_INVALID, "Tài khoản cha \"" + parent.getCode() + "\" đã ngừng dùng");
        }
        if (!parent.getSystemCode().equals(systemCode)) {
            throw new BusinessException(
                    AccountingErrorCode.PARENT_INVALID,
                    "Tài khoản cha \"" + parent.getCode() + "\" thuộc tài khoản cấp 1 khác");
        }
        if (code.length() <= parent.getCode().length() || !code.startsWith(parent.getCode())) {
            throw new BusinessException(
                    AccountingErrorCode.PARENT_INVALID,
                    "Số hiệu \"" + code + "\" phải bắt đầu bằng số hiệu tài khoản cha \"" + parent.getCode()
                            + "\" và dài hơn");
        }
    }

    private void requireCodeFree(String code) {
        Boolean inCatalog = jdbc.sql("select exists (select 1 from acc.system_account where code = :code)")
                .param("code", code)
                .query(Boolean.class)
                .single();
        if (inCatalog || accounts.existsByCodeIgnoreCase(code)) {
            throw new BusinessException(
                    AccountingErrorCode.CODE_TAKEN,
                    "Số hiệu tài khoản \"" + code
                            + "\" đã được dùng (danh mục TT99 hoặc tài khoản chi tiết của doanh nghiệp)");
        }
    }

    private static void requireExtends(String code, String systemCode, String what) {
        if (code.length() <= systemCode.length() || !code.startsWith(systemCode)) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Số hiệu không hợp lệ.",
                    List.of(new FieldViolation(
                            "code",
                            "Số hiệu phải bắt đầu bằng số hiệu " + what + " \"" + systemCode + "\" và dài hơn.")));
        }
    }

    private void lock() {
        jdbc.sql("select pg_advisory_xact_lock(hashtext(:resource), hashtext(cast(:tenant as text)))")
                .param("resource", LOCK)
                .param("tenant", TenantContext.requireTenantId())
                .query(resultSet -> {});
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy tài khoản " + id);
    }
}
