package vn.mep.platform.internal.legalparam;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.LegalParamValue;
import vn.mep.platform.LegalParamValue.Unit;

/**
 * Đọc tham số pháp lý cho người dùng của tenant ({@code /api/legal-params}, ADR 0027): tham số đang có hiệu lực ở một ngày và lịch
 * sử của một khóa. Quyền {@code platform.legal-param:read} kiểm ở service. Danh mục là tập khóa hữu hạn do bên vận hành giữ (vài
 * chục khóa) nên danh sách không phân trang, như {@code /api/tenant-settings}. Không có API ghi ở đây: luật dùng chung mọi
 * tenant, chỉ bên vận hành thêm dòng ({@link LegalParamOperatorController}).
 */
@RestController
@Profile("api")
@RequestMapping("/api/legal-params")
public class LegalParamController {

    private final LegalParamService service;

    LegalParamController(LegalParamService service) {
        this.service = service;
    }

    /** Mọi tham số đang có hiệu lực ở ngày {@code date} (mặc định hôm nay). */
    @GetMapping
    public List<LegalParamView> legalParamsInForce(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Nullable LocalDate date) {
        return service.inForce(date).stream().map(LegalParamView::of).toList();
    }

    /** Mọi dòng đã ghi của một khóa (và vùng nếu nêu), mới đến cũ. */
    @GetMapping("/history")
    public List<LegalParamHistoryView> legalParamHistory(
            @RequestParam String key, @RequestParam(required = false) @Nullable String region) {
        return service.history(key, region).stream()
                .map(LegalParamHistoryView::of)
                .toList();
    }

    /** Một tham số: khóa, vùng, giá trị (chuỗi trên dây), đơn vị, khoảng hiệu lực và căn cứ. */
    public record LegalParamView(
            String key,
            @Nullable String region,
            BigDecimal value,
            Unit unit,
            LocalDate effectiveFrom,
            @Nullable LocalDate effectiveTo,
            String sourceDoc) {

        static LegalParamView of(LegalParamValue v) {
            return new LegalParamView(
                    v.key(), v.region(), v.value(), v.unit(), v.effectiveFrom(), v.effectiveTo(), v.sourceDoc());
        }
    }

    /** Một dòng lịch sử: như {@link LegalParamView} kèm id, thứ tự ghi, người thêm và lúc thêm. */
    public record LegalParamHistoryView(
            UUID id,
            long seq,
            String key,
            @Nullable String region,
            BigDecimal value,
            Unit unit,
            LocalDate effectiveFrom,
            @Nullable LocalDate effectiveTo,
            String sourceDoc,
            String actor,
            Instant createdAt) {

        static LegalParamHistoryView of(LegalParamEntry e) {
            LegalParamValue v = e.value();
            return new LegalParamHistoryView(
                    e.id(),
                    e.seq(),
                    v.key(),
                    v.region(),
                    v.value(),
                    v.unit(),
                    v.effectiveFrom(),
                    v.effectiveTo(),
                    v.sourceDoc(),
                    e.actor(),
                    e.createdAt());
        }
    }
}
