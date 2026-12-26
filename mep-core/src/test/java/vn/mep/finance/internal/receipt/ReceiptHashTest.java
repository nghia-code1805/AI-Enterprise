package vn.mep.finance.internal.receipt;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Thêm số tham chiếu ngân hàng không đổi nội dung băm của phiếu thu đã ghi sổ, nếu không job toàn vẹn báo nhầm. */
class ReceiptHashTest {

    @Test
    void receiptsWithoutABankReferenceKeepTheHashedFieldsTheyWerePostedWith() {
        assertThat(hashed(null).keySet().toString()).doesNotContain("bankRef", "kind", "salaryLines", "supplierId");
        assertThat(hashed("FT001").get("bankRef")).isEqualTo("FT001");
    }

    private static Map<?, ?> hashed(@Nullable String bankRef) {
        return (Map<?, ?>) new Receipt(
                        new Receipt.Header(
                                UUID.randomUUID(),
                                LocalDate.of(2027, 2, 1),
                                UUID.randomUUID(),
                                ReceiptKind.CUSTOMER,
                                UUID.randomUUID(),
                                null,
                                "Người nộp",
                                BigDecimal.TEN,
                                "Thu",
                                bankRef),
                        List.of(),
                        List.of())
                .contentForHash();
    }
}
