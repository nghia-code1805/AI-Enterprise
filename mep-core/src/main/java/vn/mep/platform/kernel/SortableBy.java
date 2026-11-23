package vn.mep.platform.kernel;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Gắn trên tham số {@link PageQuery} của controller để khai báo endpoint cho sắp xếp theo thuộc tính nào. {@code sort}
 * của client chỉ được nhận khi thuộc tính nằm trong {@link #value()}; ngoài danh sách là 400, không bao giờ đi tiếp tới
 * Spring Data (tên thuộc tính tùy ý ở đó là cách dò cấu trúc dữ liệu hay làm truy vấn chậm).
 * <p>
 * Tên thuộc tính trong API chính là tên thuộc tính của thực thể JPA ({@code code}, {@code amount}, {@code createdAt}).
 * Tham số {@code PageQuery} không gắn annotation này thì mọi {@code sort} đều bị từ chối và thứ tự chỉ theo {@code id}.
 */
@Documented
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface SortableBy {

    /** Các thuộc tính cho phép sắp xếp. */
    String[] value();

    /**
     * Thứ tự dùng khi client không gửi {@code sort}, dạng {@code "<thuộc tính>[,asc|desc]"} (ví dụ {@code "code,asc"});
     * thuộc tính phải nằm trong {@link #value()}. Rỗng thì chỉ sắp theo {@code id}.
     */
    String defaultSort() default "";
}
