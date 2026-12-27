package vn.mep.purchasing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * API công khai của module <b>Mua hàng</b>: module khác chỉ được dùng interface này và các kiểu trong gói {@code events}, không chạm vào
 * {@code internal}. {@code manufacturing} dùng nó cho MRP (ADR 0053). Gọi trong transaction của người gọi.
 */
public interface PurchasingApi {

    /**
     * Hàng đang về ở ngày {@code today}, theo đơn vị cơ sở: phần chưa nhận của mọi đơn mua chưa đóng, kể cả đơn còn nháp hay chờ duyệt, và
     * dòng đề nghị mua chưa thành đơn mua mà ngày cần chưa qua. Tính cả chứng từ chưa duyệt để đề xuất vừa chuyển đổi không bị đề xuất lại;
     * đề nghị mua đã quá ngày cần thì thôi tính, vì không có thao tác nào đóng nó. Không kiểm quyền: người gọi đã kiểm quyền của mình.
     */
    List<IncomingSupply> incomingSupply(LocalDate today);

    /**
     * Lập một đề nghị mua nháp; người gọi cần quyền {@code purchasing.requisition:create}.
     *
     * @return id của đề nghị mua
     * @throws vn.mep.platform.kernel.BusinessException {@code MEP-PUR-REQUISITION-INVALID}
     */
    UUID createRequisition(UUID orgUnitId, LocalDate docDate, String description, List<RequisitionLineDraft> lines);

    /**
     * Dòng dịch vụ thứ {@code lineNo} của hóa đơn mua có số chứng từ {@code docNo}; trống khi không có hoặc hóa đơn không phải hóa đơn dịch
     * vụ. {@code maintenance} gắn nó vào phiếu bảo trì (ADR 0063). Không kiểm quyền: người gọi tự ẩn số tiền. Giữ khóa chia sẻ trên hóa đơn
     * tới hết transaction để việc đảo hóa đơn không chen vào giữa; gọi trong transaction không chỉ đọc.
     */
    Optional<ServiceInvoiceLine> serviceInvoiceLine(String docNo, int lineNo);

    /**
     * Một dòng hóa đơn mua dịch vụ.
     *
     * @param docDate ngày chứng từ của hóa đơn
     * @param expenseAccount tài khoản chi phí của dòng
     * @param amount  số tiền trước thuế (VND)
     * @param posted  hóa đơn đã ghi sổ; chưa ghi sổ thì còn đổi được
     * @param reversed hóa đơn đã bị đảo (phiếu đảo đã duyệt đủ cấp)
     */
    record ServiceInvoiceLine(
            UUID lineId,
            String docNo,
            int lineNo,
            LocalDate docDate,
            String description,
            String expenseAccount,
            BigDecimal amount,
            boolean posted,
            boolean reversed) {}

    /**
     * Hàng đang về của một mặt hàng.
     *
     * @param expectedDate ngày nhận dự kiến; trống khi đơn mua không nêu
     */
    record IncomingSupply(UUID itemId, @Nullable LocalDate expectedDate, BigDecimal quantity) {}

    /** Một dòng đề nghị mua; số lượng theo {@code uomId}. */
    record RequisitionLineDraft(
            UUID itemId,
            UUID uomId,
            BigDecimal quantity,
            LocalDate needDate,
            @Nullable String note) {}
}
