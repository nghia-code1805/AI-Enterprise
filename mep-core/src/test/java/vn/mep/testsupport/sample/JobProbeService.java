package vn.mep.testsupport.sample;

import org.springframework.boot.test.context.TestComponent;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * Service mẫu cho test danh tính hệ thống của worker (ADR 0017): quyền kiểm bằng {@code @PreAuthorize} ở chính service,
 * giống service nghiệp vụ thật được gọi từ job hay handler outbox. Nạp bằng {@code MepWorkerIntegrationTest}.
 */
@TestComponent
@Service
public class JobProbeService {

    /** Đòi quyền {@code tst.job:run}; trả một chuỗi cố định để test biết thân phương thức đã chạy. */
    @PreAuthorize("hasAuthority('tst.job:run')")
    public String run() {
        return "đã chạy";
    }
}
