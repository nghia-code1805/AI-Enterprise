package vn.mep.platform.internal.approval;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Cấp duyệt của luồng thuộc tenant hiện tại. Gọi trong transaction của service. */
public interface ApprovalFlowLevelRepository extends JpaRepository<ApprovalFlowLevel, UUID> {

    List<ApprovalFlowLevel> findByFlowIdOrderByLevelNo(UUID flowId);

    List<ApprovalFlowLevel> findByFlowIdIn(Collection<UUID> flowIds);

    boolean existsByRoleId(UUID roleId);
}
