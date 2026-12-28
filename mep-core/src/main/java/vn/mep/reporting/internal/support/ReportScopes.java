package vn.mep.reporting.internal.support;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.DataScope;
import vn.mep.platform.kernel.DataScopes;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Suy phạm vi được xem của một báo cáo từ {@link DataScopes} (thiết kế GĐ 5 mục 2.4, ADR 0074). Người gọi đã kiểm bằng
 * {@code @PreAuthorize} là người dùng <b>có</b> quyền; ở đây xét quyền đó có hiệu lực ở đâu.
 */
@Component
public class ReportScopes {

    /** Quyền xem giá vốn; giao theo đơn vị được, nên phải xét phạm vi chứ không chỉ xét có hay không. */
    static final String COST_PERMISSION = "inventory.cost:read";

    private final MasterDataApi masterData;
    private final DataScopes scopes;

    ReportScopes(MasterDataApi masterData, DataScopes scopes) {
        this.masterData = masterData;
        this.scopes = scopes;
    }

    /**
     * @param permission quyền xem của báo cáo
     * @param orgUnitId  đơn vị người dùng muốn lọc (gồm cấp dưới); {@code null} là mọi thứ họ được xem
     * @throws BusinessException {@code MEP-API-FORBIDDEN} khi {@code orgUnitId} nằm ngoài phạm vi được giao,
     *                           {@code MEP-API-VALIDATION} khi đơn vị không có trong doanh nghiệp
     */
    public ReportScope resolve(String permission, @Nullable UUID orgUnitId) {
        CurrentUser.require();
        Map<String, DataScope> held = scopes.of(Set.of(permission, COST_PERMISSION));
        Set<UUID> allowed = Objects.requireNonNull(held.get(permission)).units();
        Set<UUID> viewed = orgUnitId == null ? allowed : requested(orgUnitId, allowed);
        Set<UUID> costUnits = Objects.requireNonNull(held.get(COST_PERMISSION)).units();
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
}
