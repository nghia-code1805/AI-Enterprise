package vn.mep.accounting.internal.gl;

import java.util.Objects;
import java.util.UUID;

/**
 * Chứng từ mà một dòng sổ cái chỉ đích danh là đóng (ADR 0034): khoản mở của dòng đó khớp với khoản mở của chứng từ này, cùng
 * tài khoản và đối tượng, bất kể bên nào ghi sổ trước.
 *
 * @param docType loại chứng từ ({@code SALES_INVOICE}…)
 * @param docId   id chứng từ
 */
public record SettledDocument(String docType, UUID docId) {

    public SettledDocument {
        Objects.requireNonNull(docType, "docType");
        Objects.requireNonNull(docId, "docId");
    }
}
