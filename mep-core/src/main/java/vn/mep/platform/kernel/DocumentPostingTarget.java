package vn.mep.platform.kernel;

import java.util.UUID;

/**
 * Cổng để bộ hạch toán đặt "Đã ghi sổ" ({@code POSTED}) cho chứng từ của module nghiệp vụ sau khi đã ghi bút toán của nó (ADR
 * 0033). {@code accounting} không sửa dữ liệu nghiệp vụ và module nghiệp vụ không phụ thuộc {@code accounting}, nên interface đặt ở
 * {@code platform.kernel}: module làm chủ chứng từ cài đặt (một bean cho mỗi loại chứng từ), {@code accounting} gọi.
 * <p>
 * Bộ hạch toán gọi {@link #markPosted} trong <b>cùng transaction</b> ghi bút toán, dưới danh tính của handler outbox (hoặc của kế
 * toán khi hạch toán lại). Cài đặt phải:
 * <ul>
 *   <li>khóa chứng từ ({@code FOR UPDATE}), rồi chuyển {@code APPROVED → POSTED} bằng {@code DocumentLifecycle.markPosted};</li>
 *   <li>gọi {@code PlatformApi.notifyChange} để trang đang mở thấy trạng thái mới;</li>
 *   <li>không làm gì khi chứng từ đã {@code POSTED} (sự kiện thứ hai của cùng chứng từ, chạy lại);</li>
 *   <li>không đòi quyền ({@code @PreAuthorize}) ngoài những gì bộ hạch toán đã kiểm;</li>
 *   <li>ném ngoại lệ khi chứng từ không có hoặc ở trạng thái khác: bộ hạch toán coi là lỗi kỹ thuật, rollback cả bút toán.</li>
 * </ul>
 * Hai bean cùng {@link #documentType()} thì lõi không khởi động.
 */
public interface DocumentPostingTarget {

    /** Loại chứng từ, trùng {@code DocumentEntity.documentType()} và trường {@code documentType} của {@link PostableEvent}. */
    String documentType();

    /** Đặt chứng từ {@code documentId} của tenant hiện tại sang {@code POSTED}; đã {@code POSTED} thì không làm gì. */
    void markPosted(UUID documentId);
}
