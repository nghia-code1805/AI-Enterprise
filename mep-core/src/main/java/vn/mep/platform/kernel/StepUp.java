package vn.mep.platform.kernel;

/**
 * Đòi đăng nhập hai lớp (ADR 0023) ngay trong code nghiệp vụ, cho việc mà mã quyền không đủ để phân biệt: nhánh duyệt bằng ngoại lệ
 * tách nhiệm của Giám đốc, duyệt phiếu đảo của chứng từ đã ghi sổ. Quyền cần MFA vẫn khai bằng {@code plt.permission.requires_mfa}
 * và kiểm ở {@code @PreAuthorize}; kiểm bằng {@code CurrentUser.hasPermission} thì không step-up, nên chỗ nào đi nhánh đó phải gọi
 * {@link #require()} trước khi làm điều không đảo ngược được.
 * <p>
 * Interface ở {@code kernel}, cài đặt ở {@code platform}; module nghiệp vụ chỉ dùng interface này.
 */
public interface StepUp {

    /**
     * Token của request hiện tại phải đã qua đăng nhập hai lớp: {@code acr} đạt mức và {@code auth_time} còn trong {@code max-age}.
     * <ul>
     *   <li>Người dùng chưa thỏa: ném lỗi xác thực mà bộ lọc bảo mật dựng thành 401 step-up ({@code MEP-PLT-MFA-REQUIRED}, RFC 9470).</li>
     *   <li>Client dịch vụ hoặc kiểu xác thực lạ: từ chối (403), vì không có người gõ mã.</li>
     *   <li>Phần việc tự chạy của worker: qua, như {@code @PreAuthorize} (không có đăng nhập tương tác).</li>
     *   <li>{@code mep.security.mfa.enabled=false} (chỉ profile {@code dev}): qua.</li>
     * </ul>
     */
    void require();
}
