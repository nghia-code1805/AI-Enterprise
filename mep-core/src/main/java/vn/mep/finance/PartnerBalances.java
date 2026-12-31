package vn.mep.finance;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Cổng đọc công nợ mở của một đối tác để lập phiếu thu, phiếu chi (ADR 0034, 0069, đảo phụ thuộc): {@code finance} khai, {@code accounting}
 * cài. Gọi trong transaction của người gọi, không khóa. Đúng một bean.
 */
public interface PartnerBalances {

    /** Bên công nợ mà phiếu tiền đi đóng. */
    enum Side {
        /** Khách hàng còn nợ (Nợ 131). */
        CUSTOMER_DEBT,
        /** Doanh nghiệp đang nợ khách hàng (Có 131). */
        CUSTOMER_CREDIT,
        /** Doanh nghiệp đang nợ nhà cung cấp (Có 331). */
        SUPPLIER_DEBT,
        /** Nhà cung cấp đang nợ lại doanh nghiệp (Nợ 331). */
        SUPPLIER_CREDIT
    }

    /** Loại dùng khi phiếu chỉ đích danh một khoản công nợ mở, không qua chứng từ gốc: nợ đầu kỳ có nhiều hóa đơn chung một chứng từ. */
    String OPEN_ITEM = "OPEN_ITEM";

    /**
     * Các khoản còn mở của đối tác, đến hạn trước đứng trước.
     *
     * @param byDocument loại chứng từ được đóng theo chứng từ (gộp mọi khoản của nó); loại khác thì mỗi khoản một dòng {@link #OPEN_ITEM}
     */
    List<Item> openItems(Side side, UUID partnerId, Collection<String> byDocument);

    /** Tổng các khoản còn mở của một bên. */
    BigDecimal total(Side side, UUID partnerId);

    /** Chứng từ mà phiếu tiền sẽ thật sự đóng khi nêu {@code docId}: hóa đơn đã bị thay thế thì là hóa đơn mới nhất. */
    Target targetOf(String docType, UUID docId);

    /** Khoản công nợ mở theo id, kể cả khoản đã đóng hết; id không có thì vắng. Để hiện dòng {@link #OPEN_ITEM} của phiếu đã lập. */
    Map<UUID, Source> sourcesOf(Collection<UUID> openItemIds);

    /**
     * Nguồn của một khoản công nợ mở.
     *
     * @param docNo số chứng từ, hoặc số hóa đơn của nợ đầu kỳ
     */
    record Source(
            String sourceDocType,
            UUID sourceDocId,
            @Nullable String docNo,
            LocalDate docDate,
            @Nullable LocalDate dueDate) {}

    /** @param posted chứng từ đã vào sổ công nợ */
    record Target(UUID docId, boolean posted) {}

    /**
     * Một khoản để chọn.
     *
     * @param settleDocType loại ghi ở dòng phiếu
     * @param settleDocId   id ghi ở dòng phiếu
     * @param sourceDocType loại chứng từ gốc
     * @param docNo         số chứng từ, hoặc số hóa đơn của nợ đầu kỳ
     */
    record Item(
            String settleDocType,
            UUID settleDocId,
            String sourceDocType,
            UUID sourceDocId,
            @Nullable String docNo,
            LocalDate docDate,
            @Nullable LocalDate dueDate,
            BigDecimal openAmount) {}
}
