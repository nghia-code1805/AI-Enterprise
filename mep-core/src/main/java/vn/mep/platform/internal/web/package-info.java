/**
 * Hạ tầng web của lõi: những thứ mọi API REST dùng chung và module nghiệp vụ không tự làm lại. Hiện có quy ước
 * JSON (Jackson 3: tiền và số lượng là chuỗi, từ chối field lạ, ngày giờ ISO-8601); các mốc sau thêm xử lý lỗi
 * {@code ProblemDetail}, {@code traceId}, resolver phân trang và tài liệu OpenAPI. Quy ước REST chung ở
 * ADR 0014.
 */
@NullMarked
package vn.mep.platform.internal.web;

import org.jspecify.annotations.NullMarked;
