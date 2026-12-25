package vn.mep.reporting.internal.support;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.PermissionGrant;

/**
 * Suy phạm vi được xem từ các lần giao quyền của người dùng hiện tại (thiết kế GĐ 5 mục 2.4). Người gọi đã kiểm bằng
 * {@code @PreAuthorize} là người dùng <b>có</b> quyền; ở đây xét quyền đó có hiệu lực ở đâu.
 */
@Component
public class ReportScopes {

    /** Quyền xem giá vốn; giao theo đơn vị được, nên phải xét phạm vi chứ không chỉ xét có hay không. */
    static final String COST_PERMISSION = "inventory.cost:read";

    private final MasterDataApi masterData;

    ReportScopes(MasterDataApi masterData) {
        this.masterData = masterData;
    }

    /**
     * @param permission quyền xem của báo cáo
     * @param orgUnitId  đơn vị người dùng muốn lọc (gồm cấp dưới); {@code null} là mọi thứ họ được xem
     * @throws BusinessException {@code MEP-API-FORBIDDEN} khi {@code orgUnitId} nằm ngoài phạm vi được giao,
     *                           {@code MEP-API-VALIDATION} khi đơn vị không có trong doanh nghiệp
     */
    public ReportScope resolve(String permission, @Nullable UUID orgUnitId) {
        Set<PermissionGrant> grants = CurrentUser.require().grants();
        Set<UUID> allowed = unitsOf(grants, permission);
        Set<UUID> viewed = orgUnitId == null ? allowed : requested(orgUnitId, allowed);
        Set<UUID> costUnits = unitsOf(grants, COST_PERMISSION);
        boolean costVisible = costUnits == null || (viewed != null && costUnits.containsAll(viewed));
        return new ReportScope(viewed, costVisible);
    }

    private Set<UUID> requested(UUID orgUnitId, @Nullable Set<UUID> allowed) {
        Set<UUID> units = masterData.orgUnitsWithin(List.of(orgUnitId)).get(orgUnitId);
        if (allowed == null && units == null) {
            throw new BusinessException(
                    CommonErrorCode.VALIDATION,
                    "Đơn vị cần xem không có trong doanh nghiệp.",
                    List.of(new FieldViolation("orgUnitId", "không có trong doanh nghiệp")));
        }
        if (units == null || (allowed != null && !allowed.containsAll(units))) {
            throw new BusinessException(
                    CommonErrorCode.FORBIDDEN, "Bạn không được giao quyền xem báo cáo ở đơn vị này.");
        }
        return units;
    }

    /** Các đơn vị quyền này có hiệu lực, gồm cấp dưới; {@code null} là cả doanh nghiệp, rỗng là không có ở đâu. */
    private @Nullable Set<UUID> unitsOf(Set<PermissionGrant> grants, String permission) {
        List<PermissionGrant> held = grants.stream()
                .filter(grant -> grant.permission().equals(permission))
                .toList();
        if (held.stream().anyMatch(grant -> grant.orgUnitId() == null)) {
            return null;
        }
        Set<UUID> roots = new HashSet<>();
        held.stream().map(PermissionGrant::orgUnitId).filter(Objects::nonNull).forEach(roots::add);
        Set<UUID> units = new HashSet<>();
        masterData.orgUnitsWithin(roots).values().forEach(units::addAll);
        return units;
    }
}
