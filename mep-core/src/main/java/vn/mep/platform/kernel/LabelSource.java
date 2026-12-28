package vn.mep.platform.kernel;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Nơi tra mã và tên của một loại bản ghi (ADR 0072). Module làm chủ loại đó cài một bean; {@code platform} gom lại sau
 * {@code GET /api/labels/{kind}}. Hai bean cùng loại thì lõi không khởi động.
 */
public interface LabelSource {

    /** Loại, chữ hoa: {@code ITEM}, {@code CUSTOMER}… */
    String kind();

    /** Quyền cần có mới tra được; null là ai trong doanh nghiệp cũng tra được. */
    default @Nullable String requiredPermission() {
        return null;
    }

    /** Nhãn của các id có trong tenant hiện tại, thứ tự bất kỳ; id lạ thì bỏ qua. Gọi trong transaction, danh sách không rỗng. */
    List<EntityLabel> labels(Collection<UUID> ids);
}
