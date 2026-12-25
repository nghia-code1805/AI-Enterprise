package vn.mep.hr.internal.timeclock;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.ETags;

/** Cách suy ra công từ lượt quẹt ({@code /api/punch-settings}); quyền kiểm ở {@link PunchSettingService}. */
@RestController
@Profile("api")
@RequestMapping("/api/punch-settings")
public class PunchSettingController {

    private final PunchSettingService service;

    PunchSettingController(PunchSettingService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<PunchSettingView> current() {
        return view(service.current());
    }

    /** Lần lưu đầu gửi {@code If-Match: "0"}. */
    @PutMapping
    public ResponseEntity<PunchSettingView> change(
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody PunchSettingRequest request) {
        return view(service.change(
                ETags.parseIfMatch(ifMatch),
                new PunchSetting.Content(
                        request.graceMinutes(),
                        request.roundingMinutes(),
                        request.overtimeMinMinutes(),
                        request.duplicateMinutes())));
    }

    private static ResponseEntity<PunchSettingView> view(PunchSettingService.Current current) {
        PunchSetting.Content content = current.content();
        return ResponseEntity.ok()
                .eTag("\"" + current.version() + "\"")
                .body(new PunchSettingView(
                        content.graceMinutes(),
                        content.roundingMinutes(),
                        content.overtimeMinMinutes(),
                        content.duplicateMinutes(),
                        current.version()));
    }

    public record PunchSettingRequest(
            @Min(0) @Max(60) int graceMinutes,
            int roundingMinutes,
            @Min(0) @Max(240) int overtimeMinMinutes,
            @Min(0) @Max(60) int duplicateMinutes) {}

    public record PunchSettingView(
            int graceMinutes, int roundingMinutes, int overtimeMinMinutes, int duplicateMinutes, long version) {}
}
