package vn.mep.platform.kernel;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

/**
 * Tham số phân trang offset của một danh sách (ADR 0014), đã kiểm tra: {@code page} từ 0 (mặc định 0), {@code size} từ
 * 1 đến {@link #MAX_SIZE} (mặc định {@link #DEFAULT_SIZE}), {@code sort} chỉ theo thuộc tính trong danh sách cho phép
 * của endpoint. Controller nhận kiểu này làm tham số, kèm {@link SortableBy} để khai báo danh sách cho phép; resolver
 * của tầng web gọi {@link #parse} và lỗi thành 400 {@code MEP-API-INVALID-PARAMETER}.
 * <p>
 * {@link #toPageable()} luôn nối {@code id asc} vào cuối thứ tự: khi nhiều dòng cùng giá trị sắp xếp, PostgreSQL trả
 * chúng theo thứ tự tùy ý và có thể khác nhau giữa hai câu truy vấn, nên các trang liền nhau có thể trùng hoặc sót dòng.
 * Khóa phụ {@code id} (duy nhất) làm thứ tự xác định.
 *
 * @param page số trang, từ 0
 * @param size số dòng mỗi trang, từ 1 đến {@link #MAX_SIZE}
 * @param sort thứ tự client yêu cầu (hoặc mặc định của endpoint), chưa có khóa phụ {@code id}
 */
public record PageQuery(int page, int size, Sort sort) {

    /** Số dòng mỗi trang khi client không gửi {@code size}. */
    public static final int DEFAULT_SIZE = 20;

    /** Số dòng tối đa mỗi trang; lớn hơn là lỗi 400, không tự kẹp. */
    public static final int MAX_SIZE = 200;

    private static final String TIE_BREAKER = "id";
    private static final String SORT_FIELD = "sort";
    private static final String SORT_SHAPE = "Giá trị sort phải có dạng <thuộc tính>[,asc|desc]";
    private static final int ECHO_LIMIT = 64;

    /**
     * Vị trí dòng đầu của trang ({@code page × size}) tối đa: Spring Data JPA đổi offset sang {@code int} và ném
     * {@code InvalidDataAccessApiUsageException} (thành 500) khi vượt {@link Integer#MAX_VALUE}; chặn ở đây để client
     * nhận 400 nói rõ lỗi ở {@code page}. Không có bảng nào đủ lớn để cần trang xa hơn: dữ liệu lớn dùng keyset.
     */
    private static final String OFFSET_TOO_FAR =
            "vượt quá giới hạn: page × size không được lớn hơn " + Integer.MAX_VALUE;

    public PageQuery {
        if (page < 0) {
            throw new IllegalArgumentException("page phải từ 0, nhận " + page);
        }
        if (size < 1 || size > MAX_SIZE) {
            throw new IllegalArgumentException("size phải từ 1 đến " + MAX_SIZE + ", nhận " + size);
        }
        if (offsetExceedsLimit(page, size)) {
            throw new IllegalArgumentException(
                    "page × size không được lớn hơn " + Integer.MAX_VALUE + ", nhận " + page + " × " + size);
        }
        Objects.requireNonNull(sort, "sort");
    }

    /**
     * Phân tích tham số thô của request. Tham số vắng hoặc rỗng coi như không gửi. Mọi lỗi được gom lại và ném một lần
     * để client sửa hết trong một lượt.
     *
     * @param page        giá trị {@code page}; cùng {@code size} phải cho {@code page × size} không quá
     *                    {@link Integer#MAX_VALUE}
     * @param size        giá trị {@code size}
     * @param sort        các giá trị {@code sort} (tham số lặp lại được), mỗi giá trị dạng
     *                    {@code <thuộc tính>[,asc|desc]}, hướng mặc định {@code asc}
     * @param allowedSort thuộc tính được phép sắp xếp (tên thuộc tính của thực thể); rỗng thì mọi {@code sort} bị từ chối
     * @param defaultSort thứ tự khi client không gửi {@code sort}, dạng như một giá trị {@code sort}; null hoặc rỗng thì
     *                    chỉ sắp theo {@code id}
     * @throws BusinessException {@code INVALID_PARAMETER} với {@code errors[]} theo field {@code page}, {@code size},
     *                           {@code sort}
     * @throws IllegalArgumentException khi {@code defaultSort} (khai báo của lập trình viên) không hợp lệ hoặc nằm
     *                                  ngoài {@code allowedSort}
     */
    public static PageQuery parse(
            @Nullable String page,
            @Nullable String size,
            List<String> sort,
            Set<String> allowedSort,
            @Nullable String defaultSort) {
        List<FieldViolation> violations = new ArrayList<>();
        int pageNumber = PagingSupport.parseInt(
                page, 0, 0, Integer.MAX_VALUE, new FieldViolation("page", "phải là số nguyên không âm"), violations);
        int pageSize = PagingSupport.parseSize(size, violations);
        // Chỉ kiểm khi cả hai đã đọc được: lỗi của một trong hai thì giá trị thay thế không nói lên điều gì về vị trí.
        if (violations.isEmpty() && offsetExceedsLimit(pageNumber, pageSize)) {
            violations.add(new FieldViolation("page", OFFSET_TOO_FAR));
        }

        List<String> requested = sort.stream().filter(value -> !value.isBlank()).toList();
        List<Sort.Order> orders;
        if (requested.isEmpty()) {
            orders = defaultOrders(defaultSort, allowedSort);
        } else {
            orders = parseOrders(requested, allowedSort, violations);
        }

        PagingSupport.failIfAny(violations);
        return new PageQuery(pageNumber, pageSize, Sort.by(orders));
    }

    /**
     * {@link Pageable} cho Spring Data: thứ tự của {@link #sort()} rồi {@code id asc}, trừ khi {@code sort} đã có
     * {@code id}.
     */
    public Pageable toPageable() {
        boolean sortsById = sort.stream().anyMatch(order -> order.getProperty().equals(TIE_BREAKER));
        Sort stable = sortsById ? sort : sort.and(Sort.by(Sort.Order.asc(TIE_BREAKER)));
        return PageRequest.of(page, size, stable);
    }

    private static boolean offsetExceedsLimit(int page, int size) {
        return (long) page * size > Integer.MAX_VALUE;
    }

    private static List<Sort.Order> defaultOrders(@Nullable String defaultSort, Set<String> allowedSort) {
        if (defaultSort == null || defaultSort.isBlank()) {
            return List.of();
        }
        List<FieldViolation> problems = new ArrayList<>();
        List<Sort.Order> orders = parseOrders(List.of(defaultSort), allowedSort, problems);
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException("defaultSort '" + defaultSort + "' không hợp lệ: "
                    + problems.getFirst().message());
        }
        return orders;
    }

    private static List<Sort.Order> parseOrders(
            List<String> specs, Set<String> allowedSort, List<FieldViolation> violations) {
        List<Sort.Order> orders = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String spec : specs) {
            String[] parts = spec.split(",", -1);
            String property = parts[0].strip();
            if (parts.length > 2 || property.isEmpty()) {
                violations.add(new FieldViolation(SORT_FIELD, SORT_SHAPE));
                continue;
            }
            if (!allowedSort.contains(property)) {
                violations.add(new FieldViolation(SORT_FIELD, notAllowedMessage(property, allowedSort)));
                continue;
            }
            Sort.Direction direction = parts.length == 2 ? direction(parts[1]) : Sort.Direction.ASC;
            if (direction == null) {
                violations.add(new FieldViolation(
                        SORT_FIELD,
                        "Hướng sắp xếp của '" + property + "' phải là asc hoặc desc, không phải '" + shorten(parts[1])
                                + "'"));
                continue;
            }
            if (!seen.add(property)) {
                violations.add(new FieldViolation(SORT_FIELD, "Thuộc tính '" + property + "' được sắp xếp hai lần"));
                continue;
            }
            orders.add(new Sort.Order(direction, property));
        }
        return orders;
    }

    private static String notAllowedMessage(String property, Set<String> allowedSort) {
        if (allowedSort.isEmpty()) {
            return "Danh sách này không hỗ trợ sắp xếp";
        }
        return "Không sắp xếp theo '" + shorten(property) + "' được; chỉ nhận: "
                + String.join(", ", new TreeSet<>(allowedSort));
    }

    private static Sort.@Nullable Direction direction(String raw) {
        return switch (raw.strip().toLowerCase(Locale.ROOT)) {
            case "asc" -> Sort.Direction.ASC;
            case "desc" -> Sort.Direction.DESC;
            default -> null;
        };
    }

    /** Cắt giá trị client gửi trước khi đưa lại vào thông điệp lỗi, để một tham số dài không làm phình thân lỗi. */
    private static String shorten(String raw) {
        return raw.length() <= ECHO_LIMIT ? raw : raw.substring(0, ECHO_LIMIT) + "…";
    }
}
