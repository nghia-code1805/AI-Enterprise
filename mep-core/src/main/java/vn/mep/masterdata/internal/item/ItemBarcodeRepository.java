package vn.mep.masterdata.internal.item;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import vn.mep.masterdata.internal.MasterStatus;

/** Mã vạch của mặt hàng của tenant hiện tại. Gọi trong transaction của service. */
public interface ItemBarcodeRepository extends JpaRepository<ItemBarcode, UUID> {

    Page<ItemBarcode> findByItemId(UUID itemId, Pageable pageable);

    Optional<ItemBarcode> findByCodeAndStatus(String code, MasterStatus status);
}
