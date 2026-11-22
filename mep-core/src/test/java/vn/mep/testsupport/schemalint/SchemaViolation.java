package vn.mep.testsupport.schemalint;

/**
 * Một chỗ vi phạm quy ước bảng.
 *
 * @param rule luật bị vi phạm
 * @param object đối tượng vi phạm: {@code schema.bảng} (luật cấp bảng, khóa ngoại), {@code schema.bảng.cột}
 *     (luật cấp cột) hoặc {@code schema.kiểu} (kiểu enum)
 * @param detail giải thích ngắn bằng tiếng Việt để sửa; rỗng khi tên luật và đối tượng đã đủ rõ
 */
public record SchemaViolation(LintRule rule, String object, String detail) {

    /** Dạng một dòng để liệt kê nhiều vi phạm trong thông báo lỗi: {@code RULE object - detail}. */
    @Override
    public String toString() {
        return detail.isEmpty() ? rule + " " + object : rule + " " + object + " - " + detail;
    }
}
