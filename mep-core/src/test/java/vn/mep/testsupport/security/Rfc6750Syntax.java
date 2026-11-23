package vn.mep.testsupport.security;

/**
 * Cú pháp của header {@code WWW-Authenticate} do resource server trả về (RFC 6750, mục 3), để test ghim rằng mô tả lỗi
 * của lõi luôn hợp lệ: Tomcat thay ký tự ngoài Latin-1 bằng dấu cách, còn RFC chỉ cho phép ASCII in được trong
 * {@code error_description}.
 */
public final class Rfc6750Syntax {

    /**
     * Giá trị của {@code error_description}: {@code %x20-21 / %x23-5B / %x5D-7E}, tức ASCII in được trừ dấu nháy kép
     * và dấu gạch chéo ngược; không rỗng.
     */
    public static final String ERROR_DESCRIPTION = "[\\x20\\x21\\x23-\\x5B\\x5D-\\x7E]+";

    /** Cả giá trị header: chỉ ASCII in được (có thể chứa dấu nháy kép bao quanh các tham số). */
    public static final String HEADER_VALUE = "[\\x20-\\x7E]*";

    private Rfc6750Syntax() {}
}
