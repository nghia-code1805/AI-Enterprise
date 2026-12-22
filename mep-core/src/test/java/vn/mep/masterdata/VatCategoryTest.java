package vn.mep.masterdata;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Khóa tham số pháp lý của từng loại thuế GTGT (GĐ 2, D-19): loại không tính thuế không có khóa, nên không tra. */
class VatCategoryTest {

    @Test
    void taxedCategoriesMapToALegalParamKey() {
        assertThat(VatCategory.STANDARD.legalParamKey()).isEqualTo("vat.rate.standard");
        assertThat(VatCategory.REDUCED.legalParamKey()).isEqualTo("vat.rate.reduced");
        assertThat(VatCategory.ZERO.legalParamKey()).isEqualTo("vat.rate.zero");
    }

    @Test
    void untaxedCategoriesHaveNoKey() {
        assertThat(VatCategory.EXEMPT.legalParamKey()).isNull();
        assertThat(VatCategory.NOT_DECLARED.legalParamKey()).isNull();
    }
}
