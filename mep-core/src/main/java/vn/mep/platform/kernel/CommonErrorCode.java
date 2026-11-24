package vn.mep.platform.kernel;

/**
 * Mã lỗi chung của web, nhóm {@code API}: những lỗi mọi endpoint có thể gặp bất kể nghiệp vụ (dữ liệu sai dạng,
 * chưa đăng nhập, không có quyền, không tìm thấy, xung đột phiên bản, khóa chống gửi trùng…). Lỗi riêng của nghiệp vụ
 * đặt trong {@code enum} của module, nhóm theo schema ({@code MEP-SAL-…}); danh mục đầy đủ ở
 * {@code docs/api/ma-loi.md} và {@code ErrorCodeCatalogTest} chặn lệch giữa enum này với tài liệu đó.
 */
public enum CommonErrorCode implements ErrorCode {

    /** Dữ liệu gửi lên vi phạm ràng buộc kiểm tra (Bean Validation); chi tiết từng field ở {@code errors[]}. */
    VALIDATION("MEP-API-VALIDATION", 400, "Dữ liệu không hợp lệ"),

    /** Thân yêu cầu không phải JSON hợp lệ, sai kiểu dữ liệu hoặc có field lạ. */
    MALFORMED_BODY("MEP-API-MALFORMED-BODY", 400, "Nội dung gửi lên không đọc được"),

    /** Tham số query, path hoặc header sai dạng (ví dụ {@code size} ngoài khoảng, {@code If-Match} sai dạng). */
    INVALID_PARAMETER("MEP-API-INVALID-PARAMETER", 400, "Tham số không hợp lệ"),

    /** Thiếu header {@code Idempotency-Key} hoặc khóa sai dạng. */
    IDEMPOTENCY_KEY_INVALID("MEP-API-IDEMPOTENCY-KEY-INVALID", 400, "Thiếu hoặc sai khóa chống gửi trùng"),

    /**
     * Mã dự phòng cho lỗi 4xx chưa có mã riêng (ví dụ {@code ResponseStatusException(418)}). Khi dùng mã này,
     * {@code status} của thân lỗi là status thật; {@link #httpStatus()} = 400 chỉ là giá trị danh nghĩa.
     */
    REQUEST_REJECTED("MEP-API-REQUEST-REJECTED", 400, "Yêu cầu bị từ chối"),

    /** Chưa đăng nhập, token thiếu hoặc hết hạn. */
    UNAUTHENTICATED("MEP-API-UNAUTHENTICATED", 401, "Chưa đăng nhập hoặc phiên đã hết hạn"),

    /** Đã đăng nhập nhưng thiếu quyền thực hiện thao tác. */
    FORBIDDEN("MEP-API-FORBIDDEN", 403, "Không có quyền thực hiện"),

    /** Không có đường dẫn hoặc bản ghi được hỏi (kể cả bản ghi của tenant khác). */
    NOT_FOUND("MEP-API-NOT-FOUND", 404, "Không tìm thấy"),

    /** Đường dẫn có nhưng không nhận phương thức HTTP này. */
    METHOD_NOT_ALLOWED("MEP-API-METHOD-NOT-ALLOWED", 405, "Phương thức không được hỗ trợ"),

    /** Không trả được định dạng mà header {@code Accept} yêu cầu. */
    NOT_ACCEPTABLE("MEP-API-NOT-ACCEPTABLE", 406, "Không trả được định dạng yêu cầu"),

    /** Phiên bản dữ liệu đã đổi: người khác sửa trước (khóa lạc quan, {@code If-Match} lệch). */
    CONFLICT("MEP-API-CONFLICT", 409, "Dữ liệu đã bị người khác sửa"),

    /** Vi phạm ràng buộc của database (trùng mã, khóa ngoại…); không lộ tên ràng buộc ra ngoài. */
    DATA_INTEGRITY("MEP-API-DATA-INTEGRITY", 409, "Dữ liệu vi phạm ràng buộc"),

    /** Yêu cầu cùng {@code Idempotency-Key} đang chạy, chờ khóa quá hạn. */
    IDEMPOTENCY_IN_PROGRESS("MEP-API-IDEMPOTENCY-IN-PROGRESS", 409, "Yêu cầu trùng đang được xử lý"),

    /** Thân yêu cầu vượt giới hạn kích thước. */
    PAYLOAD_TOO_LARGE("MEP-API-PAYLOAD-TOO-LARGE", 413, "Nội dung gửi lên quá lớn"),

    /** {@code Content-Type} của yêu cầu không được hỗ trợ. */
    UNSUPPORTED_MEDIA_TYPE("MEP-API-UNSUPPORTED-MEDIA-TYPE", 415, "Kiểu nội dung không được hỗ trợ"),

    /** Cùng {@code Idempotency-Key} nhưng nội dung yêu cầu khác lần trước. */
    IDEMPOTENCY_KEY_REUSED("MEP-API-IDEMPOTENCY-KEY-REUSED", 422, "Khóa chống gửi trùng đã dùng cho yêu cầu khác"),

    /** Thao tác sửa thiếu header {@code If-Match}. */
    PRECONDITION_REQUIRED("MEP-API-PRECONDITION-REQUIRED", 428, "Thiếu phiên bản dữ liệu (If-Match)"),

    /** Lỗi không lường trước; thân phản hồi không lộ nguyên nhân, chỉ có {@code traceId} để tra log. */
    INTERNAL("MEP-API-INTERNAL", 500, "Lỗi hệ thống"),

    /** Hệ thống quá tải hoặc tài nguyên (khóa, kết nối) chưa sẵn sàng; thử lại sau. */
    BUSY("MEP-API-BUSY", 503, "Hệ thống đang bận, vui lòng thử lại");

    private final String code;
    private final int httpStatus;
    private final String title;

    CommonErrorCode(String code, int httpStatus, String title) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.title = title;
    }

    @Override
    public String code() {
        return code;
    }

    @Override
    public int httpStatus() {
        return httpStatus;
    }

    @Override
    public String title() {
        return title;
    }
}
