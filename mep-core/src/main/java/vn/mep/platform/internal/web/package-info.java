/**
 * Hạ tầng web của lõi: những thứ mọi API REST dùng chung và module nghiệp vụ không tự làm lại. Hiện có quy ước
 * JSON (Jackson 3: tiền và số lượng là chuỗi, từ chối field lạ, ngày giờ ISO-8601), {@code traceId} theo request và
 * xử lý lỗi thành {@code ProblemDetail} có mã {@code MEP-API-*} ({@code ApiProblems} là bảng ánh xạ, cùng advice của
 * Spring MVC và trang {@code /error}); các mốc sau thêm resolver phân trang và tài liệu OpenAPI. Quy ước REST chung ở
 * ADR 0014.
 */
@NullMarked
package vn.mep.platform.internal.web;

import org.jspecify.annotations.NullMarked;
