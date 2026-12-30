package vn.mep.platform.kernel;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Tra mã và tên ngay trong lõi, cho bản in và tệp xuất (ADR 0075); giao diện thì dùng {@code GET /api/labels/{loại}} (ADR 0072).
 * {@code platform} cài. Gọi trong transaction của tenant.
 */
public interface LabelDirectory {

    /**
     * Nhãn theo id, không giới hạn số id; id lạ thì vắng trong kết quả.
     *
     * @param kind loại của {@link LabelSource#kind()}; loại cần quyền riêng (nhân viên) không tra được ở đây
     */
    Map<UUID, EntityLabel> labels(String kind, Collection<UUID> ids);
}
