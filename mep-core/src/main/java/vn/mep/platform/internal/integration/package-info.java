/**
 * Việc tích hợp với hệ thống ngoài qua integration-gateway (ADR 0049, thiết kế GĐ 2 mục 7): bảng {@code plt.integration_job} và
 * {@code plt.integration_result}, cổng {@code IntegrationJobs}, job gửi việc và job áp kết quả, đường gateway ghi kết quả về.
 */
@NullMarked
package vn.mep.platform.internal.integration;

import org.jspecify.annotations.NullMarked;
