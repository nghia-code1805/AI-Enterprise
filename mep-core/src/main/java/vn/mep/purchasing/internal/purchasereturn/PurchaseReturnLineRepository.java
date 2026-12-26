package vn.mep.purchasing.internal.purchasereturn;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Dòng trả hàng của tenant hiện tại. Gọi trong transaction của phiếu kho. */
interface PurchaseReturnLineRepository extends JpaRepository<PurchaseReturnLine, UUID> {

    List<PurchaseReturnLine> findByStockMoveId(UUID stockMoveId);
}
