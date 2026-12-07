/**
 * Phần nội bộ của module <b>Nền tảng</b>: cài đặt {@code PlatformApi} ({@code DefaultPlatformApi}) và các gói
 * con hiện có (audit, changefeed, document, job, json, outbox, persistence, security, time, web). Các phần nghiệp
 * vụ của GĐ 0 (sổ tenant, người dùng và quyền, luồng duyệt, đánh số chứng từ, tham số pháp lý) sẽ thêm gói con
 * khi làm.
 * <p>
 * Module khác không được truy cập gói này; Spring Modulith chặn trong ModularityTests.
 */
@NullMarked
package vn.mep.platform.internal;

import org.jspecify.annotations.NullMarked;
