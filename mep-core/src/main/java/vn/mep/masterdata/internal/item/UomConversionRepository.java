package vn.mep.masterdata.internal.item;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import vn.mep.masterdata.internal.MasterStatus;

/** Quy đổi đơn vị tính của tenant hiện tại. Gọi trong transaction của service. */
public interface UomConversionRepository extends JpaRepository<UomConversion, UUID> {

    Page<UomConversion> findByItemId(UUID itemId, Pageable pageable);

    List<UomConversion> findByItemIdInAndStatus(Collection<UUID> itemIds, MasterStatus status);

    boolean existsByItemIdAndUomIdAndStatus(UUID itemId, UUID uomId, MasterStatus status);
}
