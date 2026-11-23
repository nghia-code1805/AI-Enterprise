package vn.mep.platform.kernel;

/**
 * Mã lỗi của API: một giá trị ổn định mà giao diện dùng để rẽ nhánh (hộp thoại "dữ liệu đã bị người khác sửa", đăng
 * nhập lại, thử lại sau), không phải đoạn chữ để hiển thị. Mỗi nhóm lỗi là một {@code enum} cài đặt giao diện này:
 * lỗi chung của web ở {@link CommonErrorCode}, lỗi nghiệp vụ ở {@code enum} riêng của từng module (xem
 * {@code docs/api/ma-loi.md}).
 * <p>
 * {@link #code()} có dạng {@code MEP-<NHÓM>-<TÊN>} (ví dụ {@code MEP-API-VALIDATION}, {@code MEP-SAL-CREDIT-LIMIT-EXCEEDED}),
 * đã đưa ra thì không đổi nghĩa và không đổi tên: giao diện và tích hợp bên ngoài so khớp chuỗi này.
 * {@link #title()} là tiêu đề chung của loại lỗi; câu cụ thể cho người dùng nằm ở {@code detail} của
 * {@link BusinessException}.
 */
public interface ErrorCode {

    /** Mã ổn định dạng {@code MEP-<NHÓM>-<TÊN>}, duy nhất trong toàn hệ thống. */
    String code();

    /** Mã trạng thái HTTP khi lỗi này trả về qua API (400–599). */
    int httpStatus();

    /** Tiêu đề tiếng Việt chung của loại lỗi, cùng một chuỗi cho mọi lần xảy ra. */
    String title();
}
