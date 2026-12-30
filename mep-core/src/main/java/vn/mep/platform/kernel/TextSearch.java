package vn.mep.platform.kernel;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.query.QueryUtils;

/**
 * Chữ người dùng gõ để tìm trong một danh sách (tham số {@code q}, ADR 0072). Tách theo khoảng trắng; một dòng khớp khi chứa
 * <b>mọi</b> từ, không phân biệt dấu, hoa thường và thứ tự. Bỏ dấu do hàm {@code plt.fold} của database làm cho cả hai vế, nên
 * chỉ có một bảng bỏ dấu. Các ký tự {@code %}, {@code _}, {@code \} trong chữ gõ vào là chữ thường.
 */
public final class TextSearch {

    /** Độ dài tối đa của {@code q}. */
    public static final int MAX_LENGTH = 100;

    /** Số từ tối đa của {@code q}. */
    public static final int MAX_WORDS = 5;

    private static final char ESCAPE = '\\';
    private static final String CODE = "code";

    private final List<String> words;

    private TextSearch(List<String> words) {
        this.words = words;
    }

    /**
     * @param q giá trị thô của tham số; null hoặc trắng là không tìm
     * @throws BusinessException {@code INVALID_PARAMETER} khi quá {@value #MAX_LENGTH} ký tự hoặc quá {@value #MAX_WORDS} từ
     */
    public static TextSearch of(@Nullable String q) {
        if (q == null || q.isBlank()) {
            return new TextSearch(List.of());
        }
        if (q.length() > MAX_LENGTH) {
            throw invalid("không được dài quá " + MAX_LENGTH + " ký tự");
        }
        if (q.indexOf('\0') >= 0) {
            throw invalid("có ký tự không hợp lệ");
        }
        List<String> words = Arrays.asList(q.strip().split("[\\s\\u00a0]+", -1));
        if (words.size() > MAX_WORDS) {
            throw invalid("không được quá " + MAX_WORDS + " từ");
        }
        return new TextSearch(List.copyOf(words));
    }

    /** Khớp với cột sinh sẵn đã bỏ dấu (thuộc tính {@code searchText} của danh mục). */
    public <T> Specification<T> inFolded(String attribute) {
        return (root, query, cb) -> matches(cb, root.get(attribute));
    }

    /** Khớp với các thuộc tính chữ chưa bỏ dấu, tính lúc truy vấn: chỉ dùng khi đã lọc hẹp, như chứng từ trong khoảng ngày. */
    public <T> Specification<T> in(String... attributes) {
        return (root, query, cb) -> {
            Expression<String> text = cb.literal("");
            for (String attribute : attributes) {
                text = cb.concat(cb.concat(text, " "), cb.coalesce(root.<String>get(attribute), ""));
            }
            return matches(cb, fold(cb, text));
        };
    }

    /**
     * Mẫu {@code like} của từng từ, chưa bỏ dấu, cho truy vấn viết tay: {@code plt.fold(cột) like all (array(select plt.fold(p) from
     * unnest(:mẫu) p))}. Rỗng là không tìm, và điều kiện đó đúng với mọi dòng.
     */
    public String[] patterns() {
        return words.stream().map(word -> "%" + escaped(word) + "%").toArray(String[]::new);
    }

    /** Điều kiện {@code attribute = value}; {@code value} null là không lọc. */
    public static <T> Specification<T> equal(String attribute, @Nullable Object value) {
        return (root, query, cb) -> value == null ? cb.conjunction() : cb.equal(root.get(attribute), value);
    }

    /**
     * Một trang danh mục có {@code code} và {@code searchText}. Khi đang tìm và danh sách xếp theo mã, dòng có mã bắt đầu bằng
     * đúng chữ đã gõ đứng trước: người thuộc mã gõ mã là thấy ngay.
     */
    public <T> Page<T> page(JpaSpecificationExecutor<T> repository, Specification<T> filter, Pageable pageable) {
        Specification<T> matching = filter.and(inFolded("searchText"));
        Sort sort = pageable.getSort();
        if (words.isEmpty() || pageable.isUnpaged() || !startsWithCodeAscending(sort)) {
            return repository.findAll(matching, pageable);
        }
        Specification<T> ranked = (root, query, cb) -> {
            // Spring Data dùng cùng điều kiện cho câu đếm; câu đếm không có thứ tự.
            if (query != null && !isCount(query.getResultType())) {
                List<Order> orders = new ArrayList<>();
                orders.add(cb.asc(codeRank(root, cb)));
                orders.addAll(QueryUtils.toOrders(sort, root, cb));
                query.orderBy(orders);
            }
            return matching.toPredicate(root, query, cb);
        };
        return repository.findAll(ranked, PageRequest.of(pageable.getPageNumber(), pageable.getPageSize()));
    }

    private Predicate matches(CriteriaBuilder cb, Expression<String> folded) {
        return cb.and(words.stream()
                .map(word -> cb.like(folded, fold(cb, cb.literal("%" + escaped(word) + "%")), ESCAPE))
                .toArray(Predicate[]::new));
    }

    private Expression<Integer> codeRank(Root<?> root, CriteriaBuilder cb) {
        Expression<String> prefix = fold(cb, cb.literal(escaped(String.join(" ", words)) + "%"));
        return cb.<Integer>selectCase()
                .when(cb.like(fold(cb, root.<String>get(CODE)), prefix, ESCAPE), cb.literal(0))
                .otherwise(cb.literal(1));
    }

    private static Expression<String> fold(CriteriaBuilder cb, Expression<String> text) {
        return cb.function("plt.fold", String.class, text);
    }

    private static String escaped(String word) {
        return word.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static boolean startsWithCodeAscending(Sort sort) {
        return sort.stream()
                .findFirst()
                .filter(order -> order.getProperty().equals(CODE) && order.isAscending())
                .isPresent();
    }

    private static boolean isCount(@Nullable Class<?> resultType) {
        return Long.class.equals(resultType) || long.class.equals(resultType);
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(
                CommonErrorCode.INVALID_PARAMETER,
                "Chữ tìm kiếm không hợp lệ.",
                List.of(new FieldViolation("q", message)));
    }
}
