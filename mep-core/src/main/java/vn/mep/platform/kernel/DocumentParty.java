package vn.mep.platform.kernel;

import java.util.Objects;
import java.util.UUID;

/**
 * Đối tượng chính của một chứng từ, để danh sách chung (hàng chờ duyệt, chứng từ của tôi) nói chứng từ này của ai (ADR 0073).
 *
 * @param kind loại nhãn tra được ở {@code GET /api/labels/{kind}}: {@code CUSTOMER}, {@code SUPPLIER}, {@code EMPLOYEE},
 *             {@code ITEM}
 */
public record DocumentParty(String kind, UUID id) {

    public static final String CUSTOMER = "CUSTOMER";
    public static final String SUPPLIER = "SUPPLIER";
    public static final String EMPLOYEE = "EMPLOYEE";
    public static final String ITEM = "ITEM";

    public DocumentParty {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(id, "id");
    }
}
