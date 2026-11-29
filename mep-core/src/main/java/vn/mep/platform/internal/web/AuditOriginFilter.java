package vn.mep.platform.internal.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.jspecify.annotations.Nullable;
import org.springframework.web.filter.OncePerRequestFilter;
import vn.mep.platform.internal.audit.AuditOrigin;

/**
 * Đặt {@link AuditOrigin} ("từ đâu" của nhật ký thay đổi, ADR 0017) cho cả request: {@code source} là
 * {@code HTTP <METHOD> <path>} (đường dẫn không kèm query, vì query có thể mang giá trị nhạy cảm) và {@code clientIp} là
 * {@code request.getRemoteAddr()}. Đứng ngay sau {@link TraceIdFilter} (xem {@code WebConfiguration}), nên mọi dòng
 * {@code plt.audit_log} ghi trong request có cùng {@code source}, {@code client_ip} và {@code trace_id}.
 * <p>
 * {@code getRemoteAddr()} là địa chỉ của kết nối TCP; sau proxy tin cậy (server.forward-headers-strategy=native,
 * server.tomcat.remoteip.internal-proxies) {@code RemoteIpValve} của Tomcat đã thay nó bằng địa chỉ client thật từ
 * {@code X-Forwarded-For}, còn header từ nguồn không tin cậy bị bỏ (M6, ForwardedHeadersIT). Filter này vì thế không bao giờ tự đọc
 * {@code X-Forwarded-For}: đọc ở đây thì client giả được. Giá trị không phải địa chỉ IP hợp lệ thì bỏ ({@link #sanitizeClientIp}) thay vì làm câu insert nhật ký lỗi và hỏng cả
 * request: sau khi có proxy, giá trị này có thể do client gửi.
 * <p>
 * Phạm vi gắn với luồng của request và được trả về như trước trong {@code finally}, kể cả khi xử lý ném lỗi, để luồng của
 * container không mang nguồn của request này sang request sau. Không khai báo bean: {@code WebConfiguration} đăng ký bằng
 * {@code FilterRegistrationBean} (Spring Boot tự đăng ký mọi {@code Filter} bean, khiến filter chạy hai lần).
 */
final class AuditOriginFilter extends OncePerRequestFilter {

    private static final int MAX_IPV4_OCTET = 255;
    private static final int MAX_IPV4_OCTET_DIGITS = 3;
    private static final int IPV4_PARTS = 4;
    private static final int IPV6_GROUPS = 8;
    private static final int MAX_IPV6_GROUP_DIGITS = 4;
    private static final int MAX_IPV6_LENGTH = 45;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        AuditOrigin origin = new AuditOrigin(
                "HTTP " + request.getMethod() + " " + request.getRequestURI(),
                sanitizeClientIp(request.getRemoteAddr()));
        try {
            AuditOrigin.callWith(origin, () -> proceed(chain, request, response));
        } catch (ChainFailure failure) {
            failure.rethrow();
        }
    }

    /** {@code Supplier} không ném được ngoại lệ có kiểm tra: gói tạm rồi {@link ChainFailure#rethrow} trả lại nguyên bản. */
    private static @Nullable Void proceed(FilterChain chain, HttpServletRequest request, HttpServletResponse response) {
        try {
            chain.doFilter(request, response);
            return null;
        } catch (IOException | ServletException e) {
            throw new ChainFailure(e);
        }
    }

    /**
     * Địa chỉ IPv4 hoặc IPv6 hợp lệ cho kiểu {@code inet} của PostgreSQL, hoặc {@code null}. Bỏ phần vùng của IPv6
     * ({@code fe80::1%eth0} thành {@code fe80::1}). Tự kiểm cú pháp, không dùng {@code InetAddress.getByName}: chuỗi không
     * phải địa chỉ bị coi là tên máy và đem đi tra DNS.
     */
    static @Nullable String sanitizeClientIp(@Nullable String raw) {
        if (raw == null) {
            return null;
        }
        int zone = raw.indexOf('%');
        String address = zone >= 0 ? raw.substring(0, zone) : raw;
        if (address.indexOf(':') < 0) {
            return isIpv4(address) ? address : null;
        }
        return isIpv6(address) ? address : null;
    }

    private static boolean isIpv4(String address) {
        String[] parts = address.split("\\.", -1);
        if (parts.length != IPV4_PARTS) {
            return false;
        }
        for (String part : parts) {
            if (part.isEmpty()
                    || part.length() > MAX_IPV4_OCTET_DIGITS
                    || !part.chars().allMatch(AuditOriginFilter::isAsciiDigit)) {
                return false;
            }
            if (Integer.parseInt(part) > MAX_IPV4_OCTET) {
                return false;
            }
        }
        return true;
    }

    /**
     * IPv6 dạng văn bản: tối đa một {@code ::} (đại diện cho ít nhất một nhóm không), các nhóm 1 đến 4 chữ số hex, đúng 8
     * nhóm khi không có {@code ::} và ít hơn 8 khi có; nhóm cuối có thể là IPv4 (tính là hai nhóm).
     */
    private static boolean isIpv6(String address) {
        if (address.length() > MAX_IPV6_LENGTH) {
            return false;
        }
        int compression = address.indexOf("::");
        if (compression >= 0 && address.indexOf("::", compression + 1) >= 0) {
            return false; // hai chỗ nén, hoặc ":::"
        }
        String[] sides = compression >= 0
                ? new String[] {address.substring(0, compression), address.substring(compression + 2)}
                : new String[] {address};
        int groups = 0;
        for (int side = 0; side < sides.length; side++) {
            if (sides[side].isEmpty()) {
                continue;
            }
            String[] parts = sides[side].split(":", -1);
            for (int i = 0; i < parts.length; i++) {
                String part = parts[i];
                boolean lastOfAddress = side == sides.length - 1 && i == parts.length - 1;
                if (lastOfAddress && part.indexOf('.') >= 0) {
                    if (!isIpv4(part)) {
                        return false;
                    }
                    groups += 2;
                } else if (isHexGroup(part)) {
                    groups++;
                } else {
                    return false;
                }
            }
        }
        return compression >= 0 ? groups < IPV6_GROUPS : groups == IPV6_GROUPS;
    }

    private static boolean isHexGroup(String group) {
        return !group.isEmpty()
                && group.length() <= MAX_IPV6_GROUP_DIGITS
                && group.chars().allMatch(c -> isAsciiDigit(c) || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F'));
    }

    private static boolean isAsciiDigit(int c) {
        return c >= '0' && c <= '9';
    }

    private static final class ChainFailure extends RuntimeException {

        private static final long serialVersionUID = 1L;

        ChainFailure(Exception cause) {
            super(cause);
        }

        void rethrow() throws ServletException, IOException {
            Throwable cause = getCause();
            if (cause instanceof ServletException servletException) {
                throw servletException;
            }
            throw (IOException) cause;
        }
    }
}
