package vn.mep.finance.internal.bank;

/**
 * Loại chứng từ một dòng sao kê khớp tới. Phiếu đảo là loại riêng vì tiền chạy ngược chiều phiếu gốc (ADR 0067): phiếu thu đảo là tiền ra,
 * phiếu chi đảo là tiền vào.
 */
public enum BankMatchDocType {
    RECEIPT("PT", "phiếu thu", Permissions.RECEIPT, """
            select r.id, r.doc_no, r.doc_date, r.cash_account_id, r.amount, r.status, r.description, r.bank_ref,
                false as shared, false as settled_elsewhere, null::uuid as order_id, null::varchar as order_code,
                null::varchar as original_no,
                exists (select 1 from fin.receipt x where x.reversal_of_id = r.id) as reversed
            from fin.receipt r
            where r.reversal_of_id is null
            """),
    PAYMENT("PC", "phiếu chi", Permissions.PAYMENT, """
            select p.id, p.doc_no, p.doc_date, p.cash_account_id, p.amount, p.status, p.description, null::varchar as bank_ref,
                p.kind in ('SALARY', 'SALARY_ADVANCE') as shared,
                exists (select 1 from fin.bank_statement_line b
                        where b.matched_doc_type = 'TRANSFER_ORDER' and b.matched_doc_id = o.id) as settled_elsewhere,
                o.id as order_id, o.code as order_code, null::varchar as original_no,
                exists (select 1 from fin.payment x where x.reversal_of_id = p.id) as reversed
            from fin.payment p
            left join fin.transfer_order_line t on t.payment_id = p.id and t.status = 'ACTIVE'
            left join fin.transfer_order o on o.id = t.transfer_order_id
            where p.reversal_of_id is null
            """),
    /** Lệnh chuyển tiền: chỉ tính phiếu còn hiệu lực trong lệnh; chưa xuất tệp thì ngân hàng chưa thể trả. */
    TRANSFER_ORDER("LCT", "lệnh chuyển tiền", Permissions.PAYMENT, """
            select o.id, o.code as doc_no, o.order_date as doc_date, o.cash_account_id,
                (select coalesce(sum(t.amount), 0) from fin.transfer_order_line t
                 where t.transfer_order_id = o.id and t.status = 'ACTIVE') as amount,
                case o.status when 'EXPORTED' then 'APPROVED' else 'DRAFT' end as status,
                'Lệnh chuyển tiền ' || o.code as description, null::varchar as bank_ref, false as shared,
                exists (select 1 from fin.transfer_order_line t join fin.bank_statement_line b
                            on b.matched_doc_type = 'PAYMENT' and b.matched_doc_id = t.payment_id
                        where t.transfer_order_id = o.id and t.status = 'ACTIVE') as settled_elsewhere,
                null::uuid as order_id, null::varchar as order_code, null::varchar as original_no, false as reversed
            from fin.transfer_order o
            """),
    /** Phiếu thu đảo: tiền đã thu trả lại khách. */
    RECEIPT_REVERSAL("PT", "phiếu thu đảo", Permissions.RECEIPT, """
            select r.id, r.doc_no, r.doc_date, r.cash_account_id, r.amount, r.status, r.description, null::varchar as bank_ref,
                false as shared, false as settled_elsewhere, null::uuid as order_id, null::varchar as order_code,
                o.doc_no as original_no, false as reversed
            from fin.receipt r join fin.receipt o on o.id = r.reversal_of_id
            """),
    /** Phiếu chi đảo: ngân hàng trả lại tiền đã chi; phiếu chi lương được trả lại từng người nên nhận nhiều dòng. */
    PAYMENT_REVERSAL("PC", "phiếu chi đảo", Permissions.PAYMENT, """
            select p.id, p.doc_no, p.doc_date, p.cash_account_id, p.amount, p.status, p.description, null::varchar as bank_ref,
                p.kind in ('SALARY', 'SALARY_ADVANCE') as shared, false as settled_elsewhere,
                null::uuid as order_id, null::varchar as order_code, o.doc_no as original_no, false as reversed
            from fin.payment p join fin.payment o on o.id = p.reversal_of_id
            """);

    private static final class Permissions {
        static final String RECEIPT = "finance.receipt:read";
        static final String PAYMENT = "finance.payment:read";
    }

    private final String prefix;
    private final String label;
    private final String readPermission;
    private final String source;

    BankMatchDocType(String prefix, String label, String readPermission, String source) {
        this.prefix = prefix;
        this.label = label;
        this.readPermission = readPermission;
        this.source = source;
    }

    /** Phần chữ đứng đầu số chứng từ. */
    String prefix() {
        return prefix;
    }

    /** Tên hiển thị, chữ thường. */
    String label() {
        return label;
    }

    /** Quyền xem loại chứng từ này; gợi ý và khớp cho thấy số, ngày, số tiền và diễn giải của nó. */
    String readPermission() {
        return readPermission;
    }

    /** Câu SQL đọc chứng từ loại này với các cột mà {@link MatchableDocuments} cần (hằng của mã, không bao giờ từ request). */
    String source() {
        return source;
    }
}
