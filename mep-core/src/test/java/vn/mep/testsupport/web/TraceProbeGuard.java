package vn.mep.testsupport.web;

import org.springframework.boot.test.context.TestComponent;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * Lần kiểm quyền mẫu cho {@link TraceProbeService}: một {@code @PreAuthorize} chạy TRƯỚC khi ghi nhật ký thay đổi và sự kiện
 * outbox, để test chứng minh {@code traceId} vẫn một giá trị sau khi tracer mở và đóng observation của lần kiểm quyền. Chỉ cần
 * đã đăng nhập, không đòi quyền cụ thể. Chỉ dùng trong test.
 */
@TestComponent
@Service
public class TraceProbeGuard {

    @PreAuthorize("isAuthenticated()")
    public void check() {}
}
