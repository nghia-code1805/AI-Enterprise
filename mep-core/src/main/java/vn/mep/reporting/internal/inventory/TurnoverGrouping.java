package vn.mep.reporting.internal.inventory;

/** Cách nhóm vòng quay tồn kho. Các đoạn SQL là hằng số trong code. */
public enum TurnoverGrouping {
    ITEM(
            "Mặt hàng",
            "t.item_id::text",
            "g.code",
            "g.name",
            "left join bi.item g on g.tenant_id = t.tenant_id and g.id = t.item_id"),
    ITEM_TYPE(
            "Loại mặt hàng",
            "g.item_type",
            "g.item_type",
            """
            case g.item_type when 'RAW_MATERIAL' then 'Nguyên vật liệu' when 'SEMI_FINISHED' then 'Bán thành phẩm'
                when 'FINISHED_GOOD' then 'Sản phẩm' when 'MERCHANDISE' then 'Hàng hóa' when 'TOOL' then 'Công cụ, dụng cụ'
                else g.item_type end""",
            "left join bi.item g on g.tenant_id = t.tenant_id and g.id = t.item_id"),
    WAREHOUSE(
            "Kho",
            "t.warehouse_id::text",
            "g.code",
            "g.name",
            "left join bi.warehouse g on g.tenant_id = t.tenant_id and g.id = t.warehouse_id");

    private final String label;
    private final String key;
    private final String code;
    private final String name;
    private final String join;

    TurnoverGrouping(String label, String key, String code, String name, String join) {
        this.label = label;
        this.key = key;
        this.code = code;
        this.name = name;
        this.join = join;
    }

    String label() {
        return label;
    }

    /** Ba cột {@code key}, {@code code}, {@code name} của nhóm. */
    String columns() {
        return "%s as key, %s as code, %s as name".formatted(key, code, name);
    }

    String join() {
        return join;
    }
}
