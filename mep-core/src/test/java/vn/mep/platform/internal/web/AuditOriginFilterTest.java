package vn.mep.platform.internal.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import vn.mep.platform.internal.audit.AuditOrigin;

/**
 * {@link AuditOriginFilter}: trong lúc xử lý request, {@link AuditOrigin} là {@code HTTP <METHOD> <path>} kèm địa chỉ máy
 * gọi; xong request (kể cả khi xử lý ném lỗi) thì luồng không còn mang nguồn của request cũ sang request sau.
 */
class AuditOriginFilterTest {

    private final AuditOriginFilter filter = new AuditOriginFilter();

    /** {@code AuditOrigin} thấy được trong chain, theo thứ tự từng request. */
    private final List<Optional<AuditOrigin>> seenInChain = new ArrayList<>();

    private final FilterChain recordingChain = (request, response) -> seenInChain.add(AuditOrigin.current());

    @Test
    void setsSourceAndClientIpInsideTheChainAndClearsThemAfterwards() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("PUT", "/api/orders/42");
        request.setRemoteAddr("10.0.0.1");

        filter.doFilter(request, new MockHttpServletResponse(), recordingChain);

        assertThat(seenInChain)
                .singleElement()
                .satisfies(
                        origin -> assertThat(origin).contains(new AuditOrigin("HTTP PUT /api/orders/42", "10.0.0.1")));
        assertThat(AuditOrigin.current()).isEmpty();
    }

    @Test
    void clearsTheOriginEvenWhenTheChainThrows() {
        FilterChain failingChain = (request, response) -> {
            seenInChain.add(AuditOrigin.current());
            throw new ServletException("xử lý hỏng");
        };

        assertThatThrownBy(() -> filter.doFilter(
                        new MockHttpServletRequest("POST", "/api/x"), new MockHttpServletResponse(), failingChain))
                .isInstanceOf(ServletException.class);

        assertThat(seenInChain)
                .singleElement()
                .satisfies(origin -> assertThat(origin).isPresent());
        assertThat(AuditOrigin.current()).isEmpty();
    }

    @Test
    void queryStringIsNotPartOfTheSource() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/orders");
        request.setQueryString("token=bí-mật&page=2");

        filter.doFilter(request, new MockHttpServletResponse(), recordingChain);

        assertThat(seenInChain.getFirst()).map(AuditOrigin::source).contains("HTTP GET /api/orders");
    }

    @Test
    void longPathIsCutToTheColumnWidth() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/" + "a".repeat(500));

        filter.doFilter(request, new MockHttpServletResponse(), recordingChain);

        assertThat(seenInChain.getFirst()).map(AuditOrigin::source).hasValueSatisfying(source -> {
            assertThat(source).hasSize(AuditOrigin.MAX_SOURCE_LENGTH);
            assertThat(source).startsWith("HTTP GET /api/aaa");
        });
    }

    @Test
    void eachRequestGetsItsOwnOrigin() throws Exception {
        filter.doFilter(new MockHttpServletRequest("GET", "/api/a"), new MockHttpServletResponse(), recordingChain);
        filter.doFilter(new MockHttpServletRequest("POST", "/api/b"), new MockHttpServletResponse(), recordingChain);

        assertThat(seenInChain)
                .extracting(origin -> origin.orElseThrow().source())
                .containsExactly("HTTP GET /api/a", "HTTP POST /api/b");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "10.0.0.1",
                "255.255.255.255",
                "0:0:0:0:0:0:0:1",
                "::1",
                "2001:db8::8a2e:370:7334",
                "::ffff:192.168.1.1",
                "1:2:3:4:5:6:7:8"
            })
    void validAddressesAreKept(String address) {
        assertThat(AuditOriginFilter.sanitizeClientIp(address)).isEqualTo(address);
    }

    @Test
    void ipv6ZoneIdIsStripped() {
        assertThat(AuditOriginFilter.sanitizeClientIp("fe80::1%eth0")).isEqualTo("fe80::1");
    }

    /**
     * Địa chỉ không hợp lệ cho kiểu {@code inet} thì bỏ (rỗng) thay vì làm câu insert nhật ký lỗi và hỏng cả request; sau khi
     * có proxy (M6) {@code getRemoteAddr()} có thể mang giá trị do client gửi.
     */
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(
            strings = {
                " ",
                "unknown",
                "localhost",
                "256.1.1.1",
                "1.2.3",
                "1.2.3.4.5",
                "1.2.3.-4",
                "1.2.3.4/24",
                ":::",
                "1::2::3",
                "12345::1",
                "1:2:3:4:5:6:7:8:9",
                "g::1",
                "::1; drop table x",
                "1:2:3:4:5:6:7"
            })
    void invalidAddressesBecomeEmpty(String address) {
        assertThat(AuditOriginFilter.sanitizeClientIp(address)).isNull();
    }
}
