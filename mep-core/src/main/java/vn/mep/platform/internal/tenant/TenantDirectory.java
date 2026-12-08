package vn.mep.platform.internal.tenant;

import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Danh sách tenant cho job của worker (ADR 0021): job chạy theo từng tenant lấy id ở đây rồi mở
 * {@code WorkerScope.callInTenant} cho từng id. Đọc qua hàm {@code SECURITY DEFINER} chỉ trả id, nên gọi được ngoài mọi
 * tenant. Tenant tạm ngưng không có trong danh sách {@link #activeTenantIds}.
 */
@Component
public class TenantDirectory {

    /** Cỡ trang tối đa của danh sách (khớp trần của hàm database). */
    public static final int MAX_BATCH = 1000;

    private final JdbcClient jdbc;

    TenantDirectory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Tối đa {@code batch} id tenant đang hoạt động, theo thứ tự id, sau {@code after} ({@code null}: từ đầu). Lấy trang kế
     * bằng id cuối của trang trước; trang ngắn hơn {@code batch} là trang cuối.
     *
     * @throws IllegalArgumentException khi {@code batch} ngoài {@code [1, MAX_BATCH]} (hàm database kẹp lô ở khoảng đó, nên
     *                                  lô lớn hơn sẽ bị cắt âm thầm và vòng lặp "trang ngắn là trang cuối" bỏ sót tenant)
     */
    public List<UUID> activeTenantIds(@Nullable UUID after, int batch) {
        requireValidBatch(batch);
        return jdbc.sql("select * from plt.list_active_tenants(cast(:after as uuid), :batch)")
                .param("after", after)
                .param("batch", batch)
                .query(UUID.class)
                .list();
    }

    private static void requireValidBatch(int batch) {
        if (batch < 1 || batch > MAX_BATCH) {
            throw new IllegalArgumentException("batch phải trong khoảng 1." + MAX_BATCH + ": " + batch);
        }
    }

    /** Tối đa {@code batch} id tenant đang hoạt động mà worker chưa khởi tạo xong. */
    List<UUID> tenantsToProvision(int batch) {
        requireValidBatch(batch);
        return jdbc.sql("select * from plt.list_tenants_to_provision(:batch)")
                .param("batch", batch)
                .query(UUID.class)
                .list();
    }
}
