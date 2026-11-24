/**
 * Công cụ test cho quy ước Web/API của lõi (ADR 0014): dựng request {@code POST} đúng quy ước
 * ({@link vn.mep.testsupport.web.ApiRequests}) và controller thăm dò ném từng loại lỗi
 * ({@link vn.mep.testsupport.web.ErrorProbeController}), cùng controller thăm dò kiểu dữ liệu trên dây (tiền, ngày giờ,
 * số đếm) cho test tài liệu OpenAPI ({@link vn.mep.testsupport.web.MoneyProbeController}). Chỉ có trong test sources.
 */
@NullMarked
package vn.mep.testsupport.web;

import org.jspecify.annotations.NullMarked;
