package vn.mep.reporting.internal.sales;

/** Cách nhóm báo cáo doanh thu. Các đoạn SQL là hằng số trong code, không bao giờ ghép giá trị người dùng gửi. */
public enum SalesGrouping {
    MONTH("Tháng", """
            to_char(s.entry_date, 'YYYY-MM') as key, to_char(s.entry_date, 'YYYY-MM') as code,
            'Tháng ' || to_char(s.entry_date, 'MM/YYYY') as name, null::text as uom""", ""),
    CUSTOMER("Khách hàng", "s.customer_id::text as key, g.code as code, g.name as name, null::text as uom", "customer"),
    ITEM("Mặt hàng", "s.item_id::text as key, g.code as code, g.name as name, g.uom_code as uom", "item"),
    ORG_UNIT("Đơn vị", "s.org_unit_id::text as key, g.code as code, g.name as name, null::text as uom", "org_unit");

    private final String label;
    private final String columns;
    private final String dimension;

    SalesGrouping(String label, String columns, String dimension) {
        this.label = label;
        this.columns = columns;
        this.dimension = dimension;
    }

    String label() {
        return label;
    }

    /** Bốn cột {@code key}, {@code code}, {@code name}, {@code uom} của nhóm. */
    String columns() {
        return columns;
    }

    /** Phép nối lấy tên của nhóm, rỗng khi nhóm theo tháng. */
    String join() {
        return dimension.isEmpty()
                ? ""
                : "left join bi.%1$s g on g.tenant_id = s.tenant_id and g.id = s.%1$s_id".formatted(dimension);
    }

    /** Tháng theo thời gian; còn lại doanh thu thuần lớn đứng trước, nhóm "Chưa phân bổ" cuối cùng. */
    String order() {
        return dimension.isEmpty() ? "key" : "(key is null), sum(revenue) - sum(reduction) desc, code, key";
    }
}
