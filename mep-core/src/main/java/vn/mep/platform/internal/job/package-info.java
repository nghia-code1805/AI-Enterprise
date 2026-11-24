/**
 * Khung job của worker (ADR 0017): {@code WorkerScope} (danh tính hệ thống và tenant cho một đoạn việc),
 * {@code JobRunner} (chạy một job, ghi {@code plt.job_run}) và cấu hình lịch ({@code @EnableScheduling}, khóa ShedLock).
 * <p>
 * Mọi bean ở đây gắn {@code @Profile("worker")}: tiến trình api không chạy job. Nội bộ module <b>Nền tảng</b>; module
 * khác không truy cập gói này.
 */
@NullMarked
package vn.mep.platform.internal.job;

import org.jspecify.annotations.NullMarked;
