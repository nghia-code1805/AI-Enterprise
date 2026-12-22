package vn.mep.masterdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import vn.mep.platform.LegalParamValue.Unit;
import vn.mep.platform.internal.legalparam.LegalParamErrorCode;
import vn.mep.platform.internal.legalparam.LegalParamService;
import vn.mep.platform.internal.legalparam.LegalParamService.NewLegalParam;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.security.ServiceClient;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.TenantFixtures;

/**
 * Thuế suất GTGT theo loại thuế của mặt hàng và ngày chứng từ (GĐ 2, D-19): tra {@code vat.rate.*} ở {@code plt.legal_param},
 * không viết cứng (nguyên tắc 4). Test migration nạp 10%, 5%, 0% từ 2000-01-01; ca chuyển giao thêm một mức mới ở năm 2090 để không
 * đụng ngày của test khác.
 */
@MepIntegrationTest
class VatRateIT {

    @Autowired
    MasterDataApi masterData;

    @Autowired
    LegalParamService legalParams;

    @Test
    void theRateFollowsTheDocumentDateAcrossAChange() {
        LocalDate change = LocalDate.of(2090, 7, 1);
        asOperator(() -> legalParams.add(new NewLegalParam(
                "vat.rate.standard",
                null,
                new BigDecimal("8"),
                Unit.PERCENT,
                change,
                null,
                "Thử chuyển giao thuế suất")));

        assertThat(rate(VatCategory.STANDARD, change.minusDays(1))).isEqualByComparingTo("10");
        assertThat(rate(VatCategory.STANDARD, change)).isEqualByComparingTo("8");
        assertThat(rate(VatCategory.REDUCED, change)).isEqualByComparingTo("5");
        assertThat(rate(VatCategory.ZERO, change)).isEqualByComparingTo("0");
    }

    @Test
    void untaxedCategoriesAreZeroWithoutALookup() {
        // trước mọi dòng tham số: loại không tính thuế vẫn ra 0 vì không tra
        LocalDate beforeAnyParam = LocalDate.of(1990, 1, 1);
        assertThat(rate(VatCategory.EXEMPT, beforeAnyParam)).isEqualByComparingTo("0");
        assertThat(rate(VatCategory.NOT_DECLARED, beforeAnyParam)).isEqualByComparingTo("0");
        // còn loại có thuế thì không có mặc định
        assertThatThrownBy(() -> rate(VatCategory.STANDARD, beforeAnyParam))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(LegalParamErrorCode.LEGAL_PARAM_NOT_FOUND));
    }

    private BigDecimal rate(VatCategory category, LocalDate on) {
        return TenantFixtures.asTenant(TenantFixtures.TENANT_A, () -> masterData.vatRate(category, on));
    }

    private static <T> T asOperator(java.util.function.Supplier<T> action) {
        SecurityContext previous = SecurityContextHolder.getContext();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(
                new MepAuthenticationToken(new ServiceClient("mep-ops", Set.of("operator.legal-param:create"))));
        SecurityContextHolder.setContext(context);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }
}
