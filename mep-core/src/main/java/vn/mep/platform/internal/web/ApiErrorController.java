package vn.mep.platform.internal.web;

import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.ErrorCode;

/**
 * Trang lỗi {@code /error} của core-api: lỗi không đi qua Spring MVC (ngoại lệ ném từ filter, {@code sendError} của
 * container hay của filter) được container chuyển tới đây bằng một lần dispatch ERROR, và cũng ra thân
 * {@code ProblemDetail} của ADR 0014. Có ngoại lệ ({@value RequestDispatcher#ERROR_EXCEPTION}) thì mã theo
 * {@link ApiProblems#fromException}, kể cả khi container đã đặt status 500; không có thì mã theo status
 * ({@value RequestDispatcher#ERROR_STATUS_CODE}, mặc định 500) kèm câu chung.
 * <p>
 * Có bean {@link ErrorController} này thì {@code ErrorMvcAutoConfiguration} lùi lại, không dựng
 * {@code BasicErrorController}. Core-worker không có lớp này (chỉ profile api) nên vẫn dùng {@code BasicErrorController}
 * của Spring Boot cho actuator: worker không phục vụ API cho người dùng. Truy cập thẳng {@code /error} (không phải lần
 * chuyển ERROR) bị chuỗi bảo mật từ chối.
 * <p>
 * Thân lỗi ghi thẳng bằng {@link ApiProblems#write}, không qua thương lượng nội dung của Spring MVC: trang lỗi không
 * được hỏng thêm lần nữa chỉ vì header {@code Accept} của client không nhận {@code application/problem+json}.
 * <p>
 * {@code @Hidden}: {@code /error} là đường nội bộ của container chứ không phải API cho client; không ẩn thì springdoc
 * liệt kê nó ở {@code openapi.json} với đủ bảy phương thức HTTP. Cấu trúc lỗi chung là một phần của hợp đồng API và
 * được mô tả ở {@code docs/api/ma-loi.md}.
 */
@Hidden
@RestController
@Profile("api")
class ApiErrorController implements ErrorController {

    private final ApiProblems problems;

    ApiErrorController(ApiProblems problems) {
        this.problems = problems;
    }

    @RequestMapping("${server.error.path:${error.path:/error}}")
    void error(HttpServletRequest request, HttpServletResponse response) throws IOException {
        problems.write(response, problemFor(request));
    }

    private ProblemDetail problemFor(HttpServletRequest request) {
        if (request.getAttribute(RequestDispatcher.ERROR_EXCEPTION) instanceof Throwable exception) {
            return problems.fromException(exception, request);
        }
        // Status dưới 400 ở trang lỗi là bất thường (chuyển tiếp nhầm tới /error): coi là lỗi hệ thống.
        int status = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE) instanceof Integer statusCode
                        && statusCode >= 400
                ? statusCode
                : 500;
        ErrorCode code = ApiProblems.codeForStatus(status);
        return problems.of(code, status, ApiProblems.defaultDetail(code), List.of(), request);
    }
}
