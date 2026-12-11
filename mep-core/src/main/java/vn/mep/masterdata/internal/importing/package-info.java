/**
 * Các loại danh mục nhập hàng loạt của dữ liệu chủ (ADR 0030): cài {@code vn.mep.platform.kernel.ImportTarget} cho khách hàng,
 * nhà cung cấp, mặt hàng và kho. {@code platform} giữ lô và vùng tạm; ở đây chỉ nói tệp có cột nào, kiểm từng dòng và ghi chính
 * thức qua service của module (nên mọi quy tắc nghiệp vụ của việc tạo tay vẫn áp dụng).
 */
@NullMarked
package vn.mep.masterdata.internal.importing;

import org.jspecify.annotations.NullMarked;
