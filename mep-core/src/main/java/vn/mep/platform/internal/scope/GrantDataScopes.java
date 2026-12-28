package vn.mep.platform.internal.scope;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.DataScope;
import vn.mep.platform.kernel.DataScopes;
import vn.mep.platform.kernel.OrgUnitDirectory;
import vn.mep.platform.kernel.PermissionGrant;

/**
 * Suy phạm vi từ các lần giao quyền của người dùng hiện tại và cây đơn vị. Không có người dùng đăng nhập (job của worker, client dịch
 * vụ) thì là cả doanh nghiệp: quyền đã được {@code @PreAuthorize} kiểm và không gắn với đơn vị nào.
 */
@Component
class GrantDataScopes implements DataScopes {

    private final OrgUnitDirectory orgUnits;

    GrantDataScopes(OrgUnitDirectory orgUnits) {
        this.orgUnits = orgUnits;
    }

    @Override
    @Transactional(readOnly = true)
    public DataScope of(String permission) {
        return of(Set.of(permission)).getOrDefault(permission, new DataScope(Set.of()));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, DataScope> of(Collection<String> permissions) {
        Map<String, DataScope> scopes = new HashMap<>();
        CurrentUser user = CurrentUser.current().orElse(null);
        if (user == null) {
            permissions.forEach(permission -> scopes.put(permission, DataScope.ALL));
            return scopes;
        }
        Map<String, Set<UUID>> roots = new HashMap<>();
        for (String permission : permissions) {
            List<PermissionGrant> held = user.grants().stream()
                    .filter(grant -> grant.permission().equals(permission))
                    .toList();
            if (held.stream().anyMatch(grant -> grant.orgUnitId() == null)) {
                scopes.put(permission, DataScope.ALL);
            } else {
                Set<UUID> units = new HashSet<>();
                held.forEach(grant -> {
                    UUID unit = grant.orgUnitId();
                    if (unit != null) {
                        units.add(unit);
                    }
                });
                roots.put(permission, units);
            }
        }
        Set<UUID> allRoots = new HashSet<>();
        roots.values().forEach(allRoots::addAll);
        Map<UUID, Set<UUID>> within = allRoots.isEmpty() ? Map.of() : orgUnits.withDescendants(allRoots);
        roots.forEach((permission, units) -> {
            Set<UUID> covered = new HashSet<>();
            units.forEach(unit -> covered.addAll(within.getOrDefault(unit, Set.of())));
            scopes.put(permission, new DataScope(covered));
        });
        return scopes;
    }
}
