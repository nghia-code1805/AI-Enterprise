package vn.mep.platform.internal.tenant;

/** Trạng thái hoạt động của tenant ({@code plt.tenant.status}); tenant {@link #SUSPENDED} không dùng được hệ thống. */
public enum TenantStatus {
    ACTIVE,
    SUSPENDED
}
