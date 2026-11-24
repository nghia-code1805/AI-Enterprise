package vn.mep.platform.internal.changefeed.web;

import java.util.List;
import java.util.UUID;

/**
 * Các đối tượng đã đổi của một loại (topic) kể từ phiên bản giao diện đã có. Chỉ có id: giao diện tải lại đối tượng qua API
 * của module nguồn (có kiểm quyền), change feed không mang dữ liệu nghiệp vụ.
 *
 * @param topic loại đối tượng, dạng {@code <module>.<bảng>} (ví dụ {@code sal.sales_order})
 * @param ids   id các đối tượng đã đổi, không trùng
 */
public record TopicChanges(String topic, List<UUID> ids) {}
