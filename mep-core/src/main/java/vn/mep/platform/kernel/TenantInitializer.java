package vn.mep.platform.kernel;

/**
 * Cổng để mỗi module nạp dữ liệu mặc định cho một tenant mới (ADR 0035): module làm chủ dữ liệu cài một bean, {@code platform}
 * ({@code TenantProvisioner}) gọi tất cả khi khởi tạo tenant, trong <b>cùng transaction</b> và dưới phạm vi tenant đó. Cùng mẫu
 * với {@link OrgUnitDirectory} và {@link DocumentPostingTarget}: {@code platform} không phụ thuộc module nghiệp vụ nên interface
 * đặt ở {@code kernel} và module nghiệp vụ cài (ví dụ {@code accounting} nạp quy tắc hạch toán mặc định theo TT99).
 * <p>
 * Cài đặt phải <b>chạy lại không hại</b> (kiểm dòng đã có rồi mới thêm). Chỉ tenant <b>chưa</b> khởi tạo đi qua cổng này:
 * tenant đã khởi tạo từ trước khi module có dữ liệu mặc định không được nạp hộ, người quản trị thêm tay (ví dụ quy tắc hạch
 * toán qua {@code /api/posting-rules}). Không đòi quyền ({@code @PreAuthorize}); chạy dưới danh tính hệ thống của worker.
 */
public interface TenantInitializer {

    /** Tên ngắn của phần khởi tạo ({@code accounting-posting-rules}…), dùng để nhận diện trong log và test. */
    String name();

    /** Nạp dữ liệu mặc định cho tenant của {@code TenantContext} hiện tại; trong transaction đang chạy. */
    void initializeCurrentTenant();
}
