package vn.mep.finance.internal.transfer;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Lần xuất tệp của tenant hiện tại. Gọi trong transaction của service. */
public interface TransferOrderExportRepository extends JpaRepository<TransferOrderExport, UUID> {

    List<TransferOrderExport> findByTransferOrderIdOrderByExportNo(UUID transferOrderId);

    Optional<TransferOrderExport> findByIdAndTransferOrderId(UUID id, UUID transferOrderId);
}
