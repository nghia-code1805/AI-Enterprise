package vn.mep.finance.internal.cash;

import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Component;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.DataScope;
import vn.mep.platform.kernel.DataScopes;

/**
 * Phạm vi đơn vị của những dữ liệu đi theo quỹ (sao kê, lệnh chuyển tiền, mẫu tệp): chúng không có đơn vị riêng nên xét theo đơn vị giữ quỹ
 * (ADR 0074).
 */
@Component
public class CashScopes {

    private final CashAccountRepository accounts;
    private final DataScopes scopes;

    CashScopes(CashAccountRepository accounts, DataScopes scopes) {
        this.accounts = accounts;
        this.scopes = scopes;
    }

    /** Quỹ mà {@code permission} của người dùng với tới; ngoài phạm vi thì như không có. */
    public Optional<CashAccount> visible(String permission, UUID cashAccountId) {
        DataScope scope = scopes.of(permission);
        return accounts.findById(cashAccountId).filter(account -> scope.contains(account.getOrgUnitId()));
    }

    /**
     * Bảo đảm {@code permission} có hiệu lực ở đơn vị giữ quỹ. Quỹ không có thì bỏ qua: người gọi báo lỗi tham chiếu của mình.
     *
     * @throws BusinessException {@code MEP-API-FORBIDDEN}
     */
    public void requireWrite(String permission, UUID cashAccountId) {
        accounts.findById(cashAccountId)
                .ifPresent(account -> scopes.requireWriteScope(
                        permission, account.getOrgUnitId(), "quỹ \"" + account.getName() + "\""));
    }

    /** Điều kiện lọc một danh sách theo thuộc tính id quỹ. */
    public <T> Specification<T> in(String permission, String cashAccountAttribute) {
        DataScope scope = scopes.of(permission);
        if (scope.isAll()) {
            return Specification.unrestricted();
        }
        Specification<CashAccount> allowed = scope.in("orgUnitId");
        return (root, query, cb) -> {
            Subquery<UUID> ids = Objects.requireNonNull(query).subquery(UUID.class);
            Root<CashAccount> account = ids.from(CashAccount.class);
            ids.select(account.get("id")).where(allowed.toPredicate(account, query, cb));
            return root.get(cashAccountAttribute).in(ids);
        };
    }
}
