package vn.mep.contracts;

/**
 * Tên header HTTP dùng chung khi core-worker gọi integration-gateway và khi gateway gọi lại API của lõi.
 * <p>
 * Mọi lệnh gửi sang gateway kèm khóa idempotency để gateway retry an toàn
 * (docs/spec/09-kien-truc.md, mục 9.4).
 */
public final class IntegrationHeaders {

    /** Khóa idempotency: gửi lại cùng khóa thì gateway không thực hiện lần hai. */
    public static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    private IntegrationHeaders() {
    }
}
