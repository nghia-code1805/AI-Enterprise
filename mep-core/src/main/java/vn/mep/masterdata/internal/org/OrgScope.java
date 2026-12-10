package vn.mep.masterdata.internal.org;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.PermissionGrant;

/**
 * Phạm vi dữ liệu theo đơn vị tổ chức cho thao tác ghi (mục 10.1, ADR 0020 và 0028): quyền giao kèm một đơn vị chỉ có hiệu lực
 * với dữ liệu thuộc đơn vị đó hoặc đơn vị con của nó; quyền giao toàn tenant ({@code org_unit_id} trống) có hiệu lực ở mọi
 * đơn vị. Gọi trong transaction của service (đi lên cây qua {@link OrgUnitRepository}). Không có người dùng đăng nhập (job
 * của worker, client dịch vụ) thì không lọc: quyền đã được {@code @PreAuthorize} kiểm.
 */
@Component
public class OrgScope {

    private final OrgUnitRepository orgUnits;

    OrgScope(OrgUnitRepository orgUnits) {
        this.orgUnits = orgUnits;
    }

    /**
     * Bảo đảm người dùng hiện tại giữ {@code permission} ở một phạm vi chứa {@code orgUnitId}.
     *
     * @throws BusinessException {@code MEP-API-FORBIDDEN} khi mọi lần giao quyền đều ở đơn vị khác
     */
    public void requireWriteScope(String permission, UUID orgUnitId, String what) {
        CurrentUser user = CurrentUser.current().orElse(null);
        if (user == null) {
            return;
        }
        Set<PermissionGrant> grants = user.grants().stream()
                .filter(grant -> grant.permission().equals(permission))
                .collect(Collectors.toSet());
        if (grants.stream().anyMatch(grant -> grant.orgUnitId() == null)) {
            return;
        }
        Set<UUID> scopes = grants.stream().map(PermissionGrant::orgUnitId).collect(Collectors.toSet());
        // Đi từ đơn vị của dữ liệu lên gốc: nằm trong phạm vi nếu một đơn vị trên đường đi được giao quyền.
        Set<UUID> visited = new HashSet<>();
        UUID current = orgUnitId;
        while (current != null && visited.add(current)) {
            if (scopes.contains(current)) {
                return;
            }
            current = orgUnits.findById(current).map(OrgUnit::getParentId).orElse(null);
        }
        throw new BusinessException(CommonErrorCode.FORBIDDEN, "Bạn không được giao quyền này ở đơn vị của " + what);
    }
}
