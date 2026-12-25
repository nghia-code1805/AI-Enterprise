package vn.mep.reporting.internal.production;

/** Cách nhóm tỷ lệ phế phẩm. Các đoạn SQL là hằng số trong code. */
public enum ScrapGrouping {
    /** Một công đoạn của một mặt hàng: hai mặt hàng cùng có công đoạn "Cắt" là hai nhóm. */
    OPERATION("Công đoạn", """
            o.item_id::text || '/' || o.op_no || '/' || o.operation_name as key, g.code as code, o.op_no as op_no,
            g.name || ' – ' || o.operation_name as name""", "item"),
    ITEM("Mặt hàng", "o.item_id::text as key, g.code as code, 0 as op_no, g.name as name", "item"),
    WORKSHOP("Phân xưởng", "o.org_unit_id::text as key, g.code as code, 0 as op_no, g.name as name", "org_unit");

    private final String label;
    private final String columns;
    private final String dimension;

    ScrapGrouping(String label, String columns, String dimension) {
        this.label = label;
        this.columns = columns;
        this.dimension = dimension;
    }

    String label() {
        return label;
    }

    String columns() {
        return columns;
    }

    String join() {
        return "left join bi.%1$s g on g.tenant_id = o.tenant_id and g.id = o.%1$s_id".formatted(dimension);
    }
}
