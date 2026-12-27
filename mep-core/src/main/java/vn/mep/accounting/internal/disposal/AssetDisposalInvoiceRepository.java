package vn.mep.accounting.internal.disposal;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Hóa đơn gắn vào chứng từ ghi giảm của tenant hiện tại. Gọi trong transaction của service. */
interface AssetDisposalInvoiceRepository extends JpaRepository<AssetDisposalInvoice, UUID> {}
