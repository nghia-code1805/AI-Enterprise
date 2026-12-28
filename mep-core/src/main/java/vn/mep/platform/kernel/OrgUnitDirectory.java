package vn.mep.platform.kernel;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Tra cứu đơn vị tổ chức cho phần của {@code platform} cần biết một {@code org_unit_id} có thật (ADR 0028, mục 5): giao vai trò
 * theo phạm vi đơn vị. {@code platform} không phụ thuộc {@code masterdata}, nên interface đặt ở đây và {@code masterdata} cài
 * đặt (đảo phụ thuộc); Spring nối bean lúc chạy.
 * <p>
 * Câu truy vấn đi qua RLS nên chỉ thấy đơn vị của tenant hiện tại. Đọc kèm khóa chia sẻ (FOR SHARE) giữ tới hết transaction của
 * người gọi, để việc ngừng dùng đơn vị không lọt giữa lúc kiểm và lúc ghi: bản cài tham gia transaction đang chạy, ngoài
 * transaction thì tự mở một transaction (khóa nhả ngay, chỉ còn là phép kiểm đọc).
 */
public interface OrgUnitDirectory {

    /** Đơn vị có trong tenant hiện tại và đang {@code ACTIVE}. */
    boolean existsActive(UUID orgUnitId);

    /**
     * Đơn vị có trong tenant hiện tại, ở mọi trạng thái (không khóa dòng). Chỉ dùng khi tham chiếu đã được ghi trước đó và
     * chỉ được lặp lại, như dòng của bút toán đảo (ADR 0032); tham chiếu mới luôn dùng {@link #existsActive}.
     */
    boolean exists(UUID orgUnitId);

    /**
     * Id của đơn vị có mã {@code code} (không phân biệt hoa thường) trong tenant hiện tại, ở mọi trạng thái, không khóa dòng.
     * Dùng cho mẫu nhập ghi mã thay cho id (số dư đầu kỳ, ADR 0045); người gọi vẫn kiểm {@link #existsActive} trước khi ghi.
     */
    Optional<UUID> idByCode(String code);

    /**
     * Mỗi đơn vị trong {@code rootIds} kèm chính nó và mọi cấp dưới, ở mọi trạng thái, không khóa dòng: phạm vi của quyền giao theo đơn
     * vị ({@link DataScopes}). Id không có trong tenant thì không có khóa.
     */
    Map<UUID, Set<UUID>> withDescendants(Collection<UUID> rootIds);
}
