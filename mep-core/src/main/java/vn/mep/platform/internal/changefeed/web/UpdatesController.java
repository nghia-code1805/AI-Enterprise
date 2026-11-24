package vn.mep.platform.internal.changefeed.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.internal.changefeed.UpdatesResult;
import vn.mep.platform.internal.changefeed.UpdatesService;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/**
 * {@code GET /api/updates?since=<version>}: giao diện hỏi mỗi 15 giây "từ phiên bản này có gì mới" (ADR 0007). Chỉ trả id
 * theo loại đối tượng, không trả dữ liệu; tải lại đối tượng đi qua API của module nguồn (có kiểm quyền).
 * <p>
 * Chỉ người dùng đăng nhập (service kiểm; client dịch vụ nhận 403). Tenant lấy từ người dùng đã xác thực, không có tham số
 * tenant. {@code since} rỗng hoặc vắng là lần hỏi đầu (trả phiên bản hiện tại); sai dạng thì 400
 * {@code MEP-API-INVALID-PARAMETER} ở field {@code since}.
 */
@RestController
@Profile("api")
@RequestMapping("/api/updates")
public class UpdatesController {

    /** Phiên bản là số nguyên không âm, tối đa 18 chữ số (vừa {@code long} có dấu). */
    private static final Pattern SINCE_PATTERN = Pattern.compile("^[0-9]{1,18}$");

    private final UpdatesService service;

    UpdatesController(UpdatesService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(
            summary = "Thay đổi kể từ một phiên bản",
            description =
                    "Trả các id đã đổi (gom theo loại đối tượng) kể từ phiên bản since của tenant người dùng. Lần hỏi đầu"
                            + " bỏ trống since để nhận phiên bản hiện tại. reset = true nghĩa là since không còn dùng được: tải lại"
                            + " toàn bộ rồi hỏi tiếp từ version. hasMore = true nghĩa là còn nữa: hỏi tiếp ngay từ version.")
    public UpdatesResponse updates(
            @RequestParam(name = "since", required = false)
                    @Parameter(
                            description =
                                    "Phiên bản của lần trả lời trước (chuỗi số thập phân); bỏ trống ở lần hỏi đầu",
                            schema = @Schema(type = "string", pattern = "^[0-9]{1,18}$"))
                    @Nullable
                    String since) {
        UpdatesResult result = service.changesSince(parseSince(since));
        List<TopicChanges> changes = result.changes().entrySet().stream()
                .map(entry -> new TopicChanges(entry.getKey(), entry.getValue()))
                .toList();
        return new UpdatesResponse(Long.toString(result.version()), result.reset(), result.hasMore(), changes);
    }

    /** Rỗng, toàn khoảng trắng hoặc vắng là {@code null} (lần hỏi đầu); sai dạng là 400 ở field {@code since}. */
    private static @Nullable Long parseSince(@Nullable String since) {
        if (since == null || since.isBlank()) {
            return null;
        }
        if (!SINCE_PATTERN.matcher(since).matches()) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Tham số since không hợp lệ.",
                    List.of(new FieldViolation(
                            "since", "Phải là số nguyên không âm (tối đa 18 chữ số) hoặc để trống")));
        }
        return Long.parseLong(since);
    }
}
