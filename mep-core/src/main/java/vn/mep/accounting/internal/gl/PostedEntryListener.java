package vn.mep.accounting.internal.gl;

import java.util.List;
import java.util.UUID;

/**
 * Bean nhận bút toán vừa ghi, gọi trong chính transaction của {@link GeneralLedger#post} sau khi các dòng đã ghi: lỗi của nó
 * làm hỏng cả bút toán. Dùng cho phần chi tiết phải luôn khớp sổ cái (công nợ mở, ADR 0034); không gọi ra ngoài, không phát
 * sự kiện.
 */
public interface PostedEntryListener {

    /**
     * Một dòng đã ghi.
     *
     * @param journalLineId id của dòng trong {@code acc.journal_line}
     * @param accountCode   số hiệu đã chuẩn hóa
     * @param systemCode    tài khoản cấp 1 của danh mục
     * @param line          dòng như người gọi đưa
     */
    record PostedLine(UUID journalLineId, String accountCode, String systemCode, LedgerLine line) {}

    /** Bút toán đã ghi: id, nội dung người gọi đưa và các dòng theo số dòng. */
    record PostedEntry(UUID entryId, LedgerPosting posting, List<PostedLine> lines) {}

    void posted(PostedEntry entry);
}
