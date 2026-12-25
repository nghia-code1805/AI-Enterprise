package vn.mep.finance.internal.transfer;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Phiếu chi trong lệnh chuyển tiền của tenant hiện tại. Gọi trong transaction của service. */
public interface TransferOrderLineRepository extends JpaRepository<TransferOrderLine, UUID> {

    List<TransferOrderLine> findByTransferOrderIdOrderByLineNo(UUID transferOrderId);

    List<TransferOrderLine> findByTransferOrderIdIn(Collection<UUID> transferOrderIds);
}
