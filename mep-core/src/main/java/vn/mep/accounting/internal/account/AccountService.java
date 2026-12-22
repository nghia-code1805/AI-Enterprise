package vn.mep.accounting.internal.account;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.AccountingErrorCode;
import vn.mep.accounting.internal.AccountingLocks;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Tài khoản kế toán chi tiết của tenant (ADR 0029); quyền {@code accounting.account:*} kiểm ở đây. Số hiệu duy nhất trong tenant và
 * không trùng danh mục TT99: kiểm dưới khóa advisory độc quyền {@link AccountingLocks#ACCOUNT_TREE} của tenant để hai request đồng
 * thời không cùng thấy "chưa có số hiệu này". Ghi sổ giữ khóa đó ở chế độ chia sẻ (ADR 0032), nên mở tài khoản con dưới tài
 * khoản đã có bút toán và ngừng dùng tài khoản còn số dư không lọt giữa lúc kiểm và lúc ghi sổ.
 */
@Service
public class AccountService {

    private static final String TOPIC = "acc.account";

    private final AccountRepository accounts;
    private final JdbcClient jdbc;
    private final AccountingLocks locks;
    private final PlatformApi platform;
    private final Clock clock;

    AccountService(
            AccountRepository accounts, JdbcClient jdbc, AccountingLocks locks, PlatformApi platform, Clock clock) {
        this.accounts = accounts;
        this.jdbc = jdbc;
        this.locks = locks;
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
     * Mở tài khoản chi tiết dưới tài khoản lá {@code catalogCode} của danh mục (mọi cấp, không chỉ cấp 1). Cây suy ra từ số hiệu:
     * nếu đã có tài khoản chi tiết có số hiệu là tiền tố của {@code code} thì tài khoản dài nhất trong số đó là cha và
     * {@code parentId} phải trỏ đúng nó; chưa có thì {@code parentId} phải trống. Không tạo được tài khoản mà số hiệu là tiền tố của
     * tài khoản đã có (tài khoản tổng hợp tạo trước con của nó).
     *
     * Tài khoản sẽ thành tổng hợp (cha chi tiết, hoặc nút lá danh mục khi chưa có cha) không được đã có bút toán: số phát sinh
     * của nó sẽ không còn thuộc tài khoản lá nào (ADR 0032).
     *
     * @throws BusinessException {@code VALIDATION} khi số hiệu không nối tiếp nút danh mục; {@code SYSTEM_ACCOUNT_INVALID},
     *     {@code PARENT_INVALID}, {@code CODE_TAKEN}, {@code ACCOUNT_HAS_ENTRIES}
     */
    @PreAuthorize("hasAuthority('accounting.account:create')")
    @Transactional
    public Account create(
            String code,
            String name,
            String catalogCode,
            @Nullable UUID parentId,
            @Nullable AccountReportTag reportTag) {
        requireExtends(code, catalogCode);
        requireTagAllowed(reportTag, catalogCode);
        locks.exclusive(AccountingLocks.ACCOUNT_TREE);
        String systemCode = requireOpenLeaf(catalogCode);
        Ancestor ancestor = nearestAncestor(code);
        if (parentId != null) {
            Account parent = accounts.findForShare(parentId)
                    .orElseThrow(() -> new BusinessException(
                            AccountingErrorCode.PARENT_INVALID, "Không tìm thấy tài khoản cha " + parentId));
            requireUsableParent(parent, code, catalogCode);
            if (ancestor == null || !ancestor.id().equals(parent.requireId())) {
                throw new BusinessException(
                        AccountingErrorCode.PARENT_INVALID,
                        "Tài khoản cha của \"" + code
                                + "\" phải là tài khoản chi tiết có số hiệu dài nhất làm tiền tố của nó"
                                + (ancestor == null ? "" : " (\"" + ancestor.code() + "\")"));
            }
        } else if (ancestor != null) {
            throw new BusinessException(
                    AccountingErrorCode.PARENT_INVALID,
                    "Đã có tài khoản \"" + ancestor.code() + "\" là tiền tố của \"" + code
                            + "\"; chọn nó làm tài khoản cha");
        }
        requireCodeFree(code);
        requireNoEntries(
                parentId == null
                        ? catalogCode
                        : Objects.requireNonNull(ancestor).code());
        if (accounts.existsByCodeStartingWithIgnoreCase(code)) {
            throw new BusinessException(
                    AccountingErrorCode.PARENT_INVALID,
                    "Đã có tài khoản chi tiết mang số hiệu bắt đầu bằng \"" + code
                            + "\"; tài khoản tổng hợp phải tạo trước các tài khoản con của nó");
        }
        Account saved = accounts.saveAndFlush(new Account(code, name, catalogCode, systemCode, parentId, reportTag));
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    /**
     * Đổi tên, ngừng dùng hoặc bật lại. Ngừng dùng đi từ dưới lên và chỉ khi tài khoản không còn số dư (ADR 0032); bật lại cần
     * tài khoản cha đang dùng. Khóa cây tài khoản <b>trước</b> khi khóa dòng, cùng thứ tự với {@link #create}, để hai thao tác
     * không chờ nhau vòng tròn.
     *
     * @throws BusinessException {@code HAS_ACTIVE_CHILDREN}, {@code ACCOUNT_HAS_BALANCE}, {@code PARENT_INVALID}, {@code REPORT_TAG_INVALID}, hoặc 409 khi
     *     {@code expectedVersion} lệch
     */
    @PreAuthorize("hasAuthority('accounting.account:update')")
    @Transactional
    public Account update(
            UUID id, long expectedVersion, String name, AccountStatus status, @Nullable AccountReportTag reportTag) {
        locks.exclusive(AccountingLocks.ACCOUNT_TREE);
        Account account = accounts.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(account, expectedVersion);
        requireTagAllowed(reportTag, account.getCatalogCode());
        if (status == AccountStatus.INACTIVE && account.getStatus() == AccountStatus.ACTIVE) {
            if (accounts.countByParentIdAndStatus(id, AccountStatus.ACTIVE) > 0) {
                throw new BusinessException(
                        AccountingErrorCode.HAS_ACTIVE_CHILDREN,
                        "Tài khoản \"" + account.getCode() + "\" còn tài khoản con đang dùng; ngừng dùng chúng trước");
            }
            BigDecimal balance = jdbc.sql("""
                            select coalesce(sum(debit - credit), 0) from acc.journal_line where account_code = :code
                            """)
                    .param("code", account.getCode())
                    .query(BigDecimal.class)
                    .single();
            if (balance.signum() != 0) {
                throw new BusinessException(
                        AccountingErrorCode.ACCOUNT_HAS_BALANCE,
                        "Tài khoản \"" + account.getCode() + "\" còn số dư " + balance.toPlainString()
                                + "; kết chuyển hết số dư trước khi ngừng dùng");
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
        account.update(name, status, reportTag);
        Account saved = accounts.saveAndFlush(account);
        platform.notifyChange(TOPIC, saved.requireId());
        return saved;
    }

    /** Nhãn báo cáo tài chính chỉ đặt được dưới các nút danh mục của nhãn đó (ADR 0043). */
    private static void requireTagAllowed(@Nullable AccountReportTag reportTag, String catalogCode) {
        if (reportTag != null && !reportTag.allowedFor(catalogCode)) {
            throw new BusinessException(
                    AccountingErrorCode.REPORT_TAG_INVALID,
                    "Nhãn " + reportTag + " không đặt được cho tài khoản dưới \"" + catalogCode + "\"; chỉ dưới "
                            + String.join(", ", reportTag.allowedPrefixes()));
        }
    }

    private record Ancestor(UUID id, String code) {}

    /**
     * Tài khoản chi tiết có số hiệu là tiền tố thực sự dài nhất của {@code code}: cha duy nhất hợp lệ của số hiệu đó. Chỉ đọc
     * {@code id} và {@code code} bằng JDBC, không nạp entity: nạp không khóa rồi {@code findForShare} cùng dòng đó sẽ thấy phiên bản
     * mới hơn khi một lệnh ngừng dùng đồng thời vừa commit và ném lỗi khóa lạc quan.
     */
    private @Nullable Ancestor nearestAncestor(String code) {
        return jdbc.sql("""
                        select id, code from acc.account
                        where starts_with(lower(:code), lower(code)) and lower(code) <> lower(:code)
                        order by length(code) desc limit 1
                        """)
                .param("code", code)
                .query((rs, row) -> new Ancestor(rs.getObject("id", UUID.class), rs.getString("code")))
                .optional()
                .orElse(null);
    }

    private record CatalogRow(String code, @Nullable LocalDate effectiveTo) {}

    /**
     * Kiểm nút danh mục mở được tài khoản chi tiết: có trong danh mục, là lá (nút có con là tài khoản tổng hợp, mở dưới con của nó),
     * và chính nó cùng các nút tổ tiên đều chưa hết hiệu lực. Trả về tài khoản cấp 1 của nhánh.
     */
    private String requireOpenLeaf(String catalogCode) {
        List<CatalogRow> chain = jdbc.sql("""
                        with recursive up as (
                            select code, parent_code, account_level, effective_to from acc.system_account where code = :code
                            union all
                            select s.code, s.parent_code, s.account_level, s.effective_to
                            from acc.system_account s join up on s.code = up.parent_code)
                        select code, effective_to from up order by account_level
                        """)
                .param("code", catalogCode)
                .query((rs, row) -> new CatalogRow(rs.getString("code"), rs.getObject("effective_to", LocalDate.class)))
                .list();
        if (chain.isEmpty()) {
            throw new BusinessException(
                    AccountingErrorCode.SYSTEM_ACCOUNT_INVALID,
                    "Tài khoản \"" + catalogCode + "\" không có trong danh mục TT99");
        }
        Boolean hasChildren = jdbc.sql("select exists (select 1 from acc.system_account where parent_code = :code)")
                .param("code", catalogCode)
                .query(Boolean.class)
                .single();
        if (hasChildren) {
            throw new BusinessException(
                    AccountingErrorCode.SYSTEM_ACCOUNT_INVALID,
                    "Tài khoản \"" + catalogCode
                            + "\" là tài khoản tổng hợp của danh mục TT99; mở tài khoản chi tiết dưới tài khoản con của nó");
        }
        LocalDate today = LocalDate.now(clock);
        for (CatalogRow row : chain) {
            if (row.effectiveTo() != null && row.effectiveTo().isBefore(today)) {
                throw new BusinessException(
                        AccountingErrorCode.SYSTEM_ACCOUNT_INVALID,
                        "Tài khoản \"" + row.code() + "\" đã hết hiệu lực từ ngày " + row.effectiveTo());
            }
        }
        return chain.get(0).code();
    }

    private void requireUsableParent(Account parent, String code, String catalogCode) {
        if (parent.getStatus() != AccountStatus.ACTIVE) {
            throw new BusinessException(
                    AccountingErrorCode.PARENT_INVALID, "Tài khoản cha \"" + parent.getCode() + "\" đã ngừng dùng");
        }
        if (!parent.getCatalogCode().equals(catalogCode)) {
            throw new BusinessException(
                    AccountingErrorCode.PARENT_INVALID,
                    "Tài khoản cha \"" + parent.getCode() + "\" thuộc tài khoản danh mục khác (\""
                            + parent.getCatalogCode() + "\")");
        }
        if (code.length() <= parent.getCode().length() || !code.startsWith(parent.getCode())) {
            throw new BusinessException(
                    AccountingErrorCode.PARENT_INVALID,
                    "Số hiệu \"" + code + "\" phải bắt đầu bằng số hiệu tài khoản cha \"" + parent.getCode()
                            + "\" và dài hơn");
        }
    }

    private void requireCodeFree(String code) {
        if (accounts.existsByCodeIgnoreCase(code)) {
            throw new BusinessException(
                    AccountingErrorCode.CODE_TAKEN,
                    "Số hiệu tài khoản \"" + code + "\" đã được dùng trong doanh nghiệp");
        }
    }

    private static void requireExtends(String code, String catalogCode) {
        if (code.length() <= catalogCode.length() || !code.startsWith(catalogCode)) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Số hiệu không hợp lệ.",
                    List.of(new FieldViolation(
                            "code",
                            "Số hiệu phải bắt đầu bằng số hiệu tài khoản danh mục \"" + catalogCode
                                    + "\" và dài hơn.")));
        }
    }

    /** Tài khoản {@code code} (số hiệu như đã ghi sổ) chưa có dòng bút toán nào. */
    private void requireNoEntries(String code) {
        Boolean hasEntries = jdbc.sql("select exists (select 1 from acc.journal_line where account_code = :code)")
                .param("code", code)
                .query(Boolean.class)
                .single();
        if (hasEntries) {
            throw new BusinessException(
                    AccountingErrorCode.ACCOUNT_HAS_ENTRIES,
                    "Tài khoản \"" + code
                            + "\" đã có bút toán nên không mở tài khoản con dưới nó được (nó sẽ thành tài khoản"
                            + " tổng hợp còn số phát sinh)");
        }
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy tài khoản " + id);
    }
}
