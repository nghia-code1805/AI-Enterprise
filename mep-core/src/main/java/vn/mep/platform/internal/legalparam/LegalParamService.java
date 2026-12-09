package vn.mep.platform.internal.legalparam;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import vn.mep.platform.LegalParamValue;
import vn.mep.platform.LegalParamValue.Unit;
import vn.mep.platform.internal.security.Operators;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Tra và thêm tham số pháp lý (ADR 0006, ADR 0027). Tra cho module nghiệp vụ ({@link #lookup}) không kiểm quyền: luật là thông
 * tin công khai và người gọi là code của lõi; API cho người dùng ({@link #inForce}, {@link #history}) cần quyền
 * {@code platform.legal-param:read}; thêm dòng ({@link #add}) chỉ client dịch vụ của bên vận hành có
 * {@code operator.legal-param:create}.
 * <p>
 * Không {@code @Transactional}: bảng dùng chung mọi tenant không có RLS, và việc thêm dòng đứng ngoài mọi tenant (hàm
 * {@code SECURITY DEFINER} từ chối khi đang ở phạm vi tenant), mỗi lời gọi là một câu lệnh tự commit.
 */
@Service
public class LegalParamService {

    private static final Pattern KEY = Pattern.compile("^[a-z][a-z0-9_]*(\\.[a-z0-9_]+)*$");
    private static final Pattern REGION = Pattern.compile("^[A-Z0-9-]{1,8}$");
    private static final int MAX_KEY_LENGTH = 100;
    private static final int MAX_SCALE = 6;
    private static final int MAX_INTEGER_DIGITS = 13;

    private final LegalParamRepository repository;
    private final Clock clock;

    LegalParamService(LegalParamRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /** Dòng cần thêm (đã qua kiểm dạng ở controller; service kiểm lại vì còn người gọi khác). */
    public record NewLegalParam(
            String key,
            @Nullable String region,
            BigDecimal value,
            Unit unit,
            LocalDate effectiveFrom,
            @Nullable LocalDate effectiveTo,
            String sourceDoc) {}

    /**
     * Tham số có hiệu lực của (khóa, vùng) ở ngày nghiệp vụ {@code on}. Không có (chưa nạp, chưa tới ngày hiệu lực hoặc đã hết hạn)
     * là lỗi chứ không trả giá trị mặc định: tính thuế hay lương với một con số đoán là sai thầm lặng.
     *
     * @throws BusinessException {@link LegalParamErrorCode#LEGAL_PARAM_NOT_FOUND}
     */
    public LegalParamValue lookup(String key, @Nullable String region, LocalDate on) {
        String normalizedRegion = blankToNull(region);
        return repository
                .find(key, normalizedRegion, on)
                .orElseThrow(() -> new BusinessException(
                        LegalParamErrorCode.LEGAL_PARAM_NOT_FOUND,
                        "Chưa có tham số pháp lý \"" + key + "\""
                                + (normalizedRegion == null ? "" : " vùng " + normalizedRegion)
                                + " có hiệu lực ngày " + on));
    }

    /** Mọi tham số có hiệu lực ở ngày {@code on} (mặc định hôm nay theo {@link Clock}), theo khóa rồi vùng. */
    @PreAuthorize("hasAuthority('platform.legal-param:read')")
    public List<LegalParamValue> inForce(@Nullable LocalDate on) {
        return repository.inForce(on == null ? LocalDate.now(clock) : on);
    }

    /** Mọi dòng đã ghi của một khóa (và vùng nếu nêu), mới đến cũ; để xem luật đã đổi những lần nào và ai thêm. */
    @PreAuthorize("hasAuthority('platform.legal-param:read')")
    public List<LegalParamEntry> history(String key, @Nullable String region) {
        return repository.history(key, blankToNull(region));
    }

    /**
     * Thêm một dòng tham số pháp lý. Đổi luật là thêm dòng mới có {@code effectiveFrom} (không sửa dòng cũ); sửa dòng nhập
     * sai là thêm dòng cùng (khóa, vùng, {@code effectiveFrom}), dòng ghi sau thay dòng ghi trước. Một khóa giữ nguyên đơn vị.
     *
     * @return id của dòng mới
     * @throws BusinessException {@code VALIDATION} khi dữ liệu sai dạng; {@link LegalParamErrorCode#LEGAL_PARAM_UNIT_MISMATCH}
     *     khi đổi đơn vị so với các dòng đã có
     * @throws org.springframework.security.access.AccessDeniedException khi người gọi không phải client dịch vụ
     */
    @PreAuthorize("hasAuthority('operator.legal-param:create')")
    public UUID add(NewLegalParam param) {
        String actor = Operators.requireOperator();
        String region = blankToNull(param.region());
        validate(param, region);
        repository.unitOf(param.key()).ifPresent(existing -> {
            if (existing != param.unit()) {
                throw new BusinessException(
                        LegalParamErrorCode.LEGAL_PARAM_UNIT_MISMATCH,
                        "Khóa \"" + param.key() + "\" đang dùng đơn vị " + existing + ", không thể thêm dòng đơn vị "
                                + param.unit() + ".");
            }
        });
        return repository.add(
                param.key(),
                region,
                param.value(),
                param.unit(),
                param.effectiveFrom(),
                param.effectiveTo(),
                param.sourceDoc().strip(),
                actor);
    }

    private static void validate(NewLegalParam param, @Nullable String region) {
        List<FieldViolation> violations = new ArrayList<>();
        if (param.key().length() > MAX_KEY_LENGTH || !KEY.matcher(param.key()).matches()) {
            violations.add(new FieldViolation(
                    "key", "Khóa gồm chữ thường, số, gạch dưới, các đoạn nối bằng dấu chấm, tối đa 100 ký tự."));
        }
        if (region != null && !REGION.matcher(region).matches()) {
            violations.add(new FieldViolation("region", "Vùng gồm chữ hoa, số, gạch ngang, tối đa 8 ký tự."));
        }
        BigDecimal value = param.value();
        if (value.signum() < 0) {
            violations.add(new FieldViolation("value", "Giá trị không được âm."));
        } else if (value.stripTrailingZeros().scale() > MAX_SCALE) {
            violations.add(new FieldViolation("value", "Tối đa " + MAX_SCALE + " chữ số thập phân."));
        } else if (value.stripTrailingZeros().precision()
                        - value.stripTrailingZeros().scale()
                > MAX_INTEGER_DIGITS) {
            violations.add(new FieldViolation("value", "Phần nguyên tối đa " + MAX_INTEGER_DIGITS + " chữ số."));
        }
        if (param.unit() == Unit.VND
                && value.signum() >= 0
                && value.stripTrailingZeros().scale() > 0) {
            violations.add(new FieldViolation("value", "Số tiền đồng phải là số nguyên (VND không có phần lẻ)."));
        }
        if (param.effectiveTo() != null && param.effectiveTo().isBefore(param.effectiveFrom())) {
            violations.add(new FieldViolation("effectiveTo", "Không được trước ngày bắt đầu hiệu lực."));
        }
        if (param.sourceDoc().isBlank()) {
            violations.add(new FieldViolation("sourceDoc", "Phải nêu văn bản pháp luật làm căn cứ."));
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION, "Tham số pháp lý không hợp lệ.", violations);
        }
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
