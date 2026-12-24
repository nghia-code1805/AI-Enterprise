package vn.mep.hr.internal.paycomponent;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/**
 * Một khoản lương với nội dung của phiên bản hiệu lực ở một ngày: đầu vào của phép tính lương.
 *
 * @param exemptParam  khóa tham số pháp lý của mức miễn thuế; chỉ có với {@code EXEMPT_UP_TO}
 * @param exemptAmount mức miễn thuế doanh nghiệp tự nhập; chỉ có với {@code EXEMPT_UP_TO} không dùng khóa
 * @param accountCode  tài khoản Nợ thay nhóm chi phí của khoản thu nhập, hoặc tài khoản Có của khấu trừ và chi phí doanh nghiệp
 */
public record PayRule(
        String code,
        String name,
        PayComponentKind kind,
        PayAppliesTo appliesTo,
        Formula formula,
        @Nullable TaxTreatment taxTreatment,
        @Nullable String exemptParam,
        @Nullable BigDecimal exemptAmount,
        boolean insurable,
        boolean overtimeBase,
        @Nullable String accountCode) {}
