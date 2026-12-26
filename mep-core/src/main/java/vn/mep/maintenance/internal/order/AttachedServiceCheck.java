package vn.mep.maintenance.internal.order;

import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.purchasing.SupplierInvoiceReversalCheck;

/** Dòng dịch vụ đang gắn phiếu bảo trì thì hóa đơn chưa đảo được (ADR 0068): chi phí của phiếu sẽ trỏ vào hóa đơn không còn hiệu lực. */
@Component
class AttachedServiceCheck implements SupplierInvoiceReversalCheck {

    private final OrderServiceLineRepository services;

    AttachedServiceCheck(OrderServiceLineRepository services) {
        this.services = services;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<String> problemsOf(Invoice invoice) {
        return services.attachedTo(invoice.docNo()).stream()
                .map(line -> "Dòng " + line.lineNo() + " đang gắn phiếu bảo trì " + line.orderCode()
                        + "; gỡ khỏi phiếu bảo trì trước.")
                .toList();
    }
}
