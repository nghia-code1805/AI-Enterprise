package vn.mep.testsupport.web;

import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.internal.web.TraceIds;

/**
 * Endpoint thăm dò {@code traceId} cho test chạy trên máy chủ thật ({@code TraceIdPropagationIT}): một {@code POST} ghi
 * thực thể + sự kiện outbox + dòng log, một {@code GET} gây lỗi 500 sau khi ghi log, một {@code GET} gọi {@code sendError}
 * để container chuyển sang {@code /error}. Nạp bởi {@code MepWebServerTestConfiguration}; {@code @Hidden} nên không vào
 * {@code openapi.json}.
 */
@TestComponent
@RestController
@Profile("api")
@Hidden
@RequestMapping(TraceProbeController.BASE_PATH)
public class TraceProbeController {

    /** Đường dẫn gốc của các endpoint thăm dò. */
    public static final String BASE_PATH = "/api/test/trace-probe";

    private static final Logger log = LoggerFactory.getLogger(TraceProbeController.class);

    private final TraceProbeService service;

    public TraceProbeController(TraceProbeService service) {
        this.service = service;
    }

    /** Ghi thực thể, sự kiện và log; trả {@code traceId} thấy ở MDC và ở request attribute, cùng id đã ghi. */
    @PostMapping
    public ProbeView write(@RequestParam("marker") String marker, HttpServletRequest request) {
        TraceProbeService.Written written = service.write(marker);
        return new ProbeView(written.entityId(), written.eventId(), written.mdcTraceId(), TraceIds.current(request));
    }

    /** 500 {@code MEP-API-INTERNAL} sau một dòng log của service. */
    @GetMapping("/fail")
    public void fail(@RequestParam("marker") String marker) {
        service.fail(marker);
    }

    /**
     * Endpoint có biến đường dẫn, để {@code ManagementPortIT} kiểm nhãn {@code uri} của {@code http_server_requests} là mẫu
     * ({@code /echo/{id}}) chứ không phải giá trị id thật (mỗi id một chuỗi thời gian, và id nghiệp vụ lọt vào kho số liệu).
     */
    @GetMapping("/echo/{id}")
    public String echo(@PathVariable("id") String id) {
        return "ok";
    }

    /** Ghi log rồi {@code sendError(400)}: lỗi không có thân, container chuyển sang {@code /error} (lần dispatch ERROR). */
    @GetMapping("/send-error")
    public void sendError(@RequestParam("marker") String marker, HttpServletResponse response) throws IOException {
        log.info("Trace probe sendError {}", marker);
        response.sendError(HttpServletResponse.SC_BAD_REQUEST);
    }

    /** Kết quả của {@link #write}; {@code mdcTraceId} {@code null} nếu MDC trống (không được xảy ra qua filter). */
    public record ProbeView(
            UUID entityId, UUID eventId, @Nullable String mdcTraceId, String requestTraceId) {}
}
