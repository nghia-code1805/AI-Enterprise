package vn.mep.testsupport;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Khai lớp test tích hợp này chứng minh phạm vi đơn vị (ADR 0074) của các loại chứng từ {@link #value()} bằng hai chi nhánh: người của
 * chi nhánh này không xem, không ghi được chứng từ của chi nhánh kia. {@code DocumentScopeCoverageTest} đối chiếu các khai báo với
 * danh sách loại chưa áp.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface CoversDocumentScope {

    /** Mã loại chứng từ, như {@code SALES_ORDER}. */
    String[] value();
}
