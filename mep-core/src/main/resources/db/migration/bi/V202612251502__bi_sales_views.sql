-- View của báo cáo doanh thu, lãi gộp và đối chiếu với sổ cái (GĐ 5 lát 0b, ADR 0060, thiết kế GĐ 5 mục 4).
-- Chỉ lấy chứng từ đã ghi sổ. Giá vốn chia theo tỷ lệ giữ nguyên số lẻ; chỉ làm tròn ở số hiện ra.

create view bi.sales_line with (security_invoker = true) as
-- Hóa đơn bán: giá vốn của dòng giao hàng chia theo số lên hóa đơn.
select l.tenant_id, i.einvoice_date as entry_date, 'INVOICE'::text as source, i.org_unit_id, i.customer_id, l.item_id, l.quantity,
    l.amount as revenue, 0::numeric as reduction, d.cost_amount * l.quantity / d.base_quantity as cost
from sal.invoice i
    join sal.invoice_line l on l.tenant_id = i.tenant_id and l.invoice_id = i.id
    join sal.delivery_line d on d.tenant_id = l.tenant_id and d.id = l.delivery_line_id
where i.status = 'POSTED'
union all
-- Hàng trả lại và giảm giá: giá vốn chỉ giảm khi hàng đã về kho, tính cùng ngày với doanh thu bị trừ (TK-5).
select l.tenant_id, r.einvoice_date, r.kind, r.org_unit_id, r.customer_id, l.item_id, -coalesce(l.quantity, 0), 0, l.amount,
    -coalesce((select sum(b.cost_amount) from sal.return_receipt_line b
        where b.tenant_id = l.tenant_id and b.sales_return_id = r.id and b.sales_return_line_id = l.id and not b.reversed), 0)
from sal.sales_return r
    join sal.sales_return_line l on l.tenant_id = r.tenant_id and l.sales_return_id = r.id
where r.status = 'POSTED'
union all
-- Hóa đơn mua lệch giá: phần của hàng đã xuất vào thẳng 632.
select a.tenant_id, a.adjusted_on, 'PRICE_ADJUSTMENT', w.org_unit_id, null, a.item_id, 0, 0, 0, a.issued_amount
from inv.cost_adjustment a
    join pur.supplier_invoice s on s.tenant_id = a.tenant_id and s.id = a.source_doc_id
    join md.warehouse w on w.tenant_id = a.tenant_id and w.id = a.warehouse_id
where a.source_doc_type = 'SUPPLIER_INVOICE' and s.status = 'POSTED' and a.issued_amount <> 0
union all
-- Chênh lệch giá thành vào giá vốn, ngày cuối tháng. Phiếu đảo lưu cùng dấu với chứng từ gốc nên đổi dấu ở đây.
select v.tenant_id, c.doc_date, 'COSTING', null, null, v.item_id, 0, 0, 0,
    case when c.reversal_of_id is null then v.amount else -v.amount end
from acc.costing_run_variance v
    join acc.costing_run c on c.tenant_id = v.tenant_id and c.id = v.costing_run_id
where v.target = 'COGS' and c.status = 'POSTED'
union all
-- Phần của hàng bán sau cuối tháng, ngày duyệt giá thành; đã mang dấu.
select v.tenant_id, v.entry_date, 'COSTING', null, null, v.item_id, 0, 0, 0, v.amount
from acc.costing_run_late_variance v
where v.target = 'COGS';
comment on view bi.sales_line is 'Doanh thu, giảm trừ và giá vốn theo ngày hóa đơn; đơn vị và khách hàng trống khi không chia được';

create view bi.cost_movement with (security_invoker = true) as
select d.tenant_id, d.delivered_on as entry_date, d.org_unit_id, d.item_id, d.cost_amount as cost
from sal.delivery_line d
union all
select d.tenant_id, m.doc_date, d.org_unit_id, d.item_id, -d.cost_amount
from sal.delivery_line d
    join inv.stock_move m on m.tenant_id = d.tenant_id and m.reversal_of_id = d.stock_move_id
where d.reversed and m.status = 'POSTED'
union all
select b.tenant_id, m.doc_date, m.org_unit_id, l.item_id, -b.cost_amount
from sal.return_receipt_line b
    join sal.sales_return_line l on l.tenant_id = b.tenant_id and l.id = b.sales_return_line_id
    join inv.stock_move m on m.tenant_id = b.tenant_id and m.id = b.stock_move_id
union all
select b.tenant_id, m.doc_date, m.org_unit_id, l.item_id, b.cost_amount
from sal.return_receipt_line b
    join sal.sales_return_line l on l.tenant_id = b.tenant_id and l.id = b.sales_return_line_id
    join inv.stock_move m on m.tenant_id = b.tenant_id and m.reversal_of_id = b.stock_move_id
where b.reversed and m.status = 'POSTED';
comment on view bi.cost_movement is 'Giá vốn theo ngày hàng ra kho (dương) và hàng trả lại vào kho (âm): ngày mà sổ cái ghi 632';

create view bi.delivery_invoicing with (security_invoker = true) as
select d.tenant_id, d.id as delivery_line_id, d.delivered_on as entry_date, d.item_id, d.base_quantity as quantity, d.cost_amount as cost
from sal.delivery_line d
union all
select d.tenant_id, d.id, m.doc_date, d.item_id, -d.base_quantity, -d.cost_amount
from sal.delivery_line d
    join inv.stock_move m on m.tenant_id = d.tenant_id and m.reversal_of_id = d.stock_move_id
where d.reversed and m.status = 'POSTED'
union all
select l.tenant_id, l.delivery_line_id, i.einvoice_date, l.item_id, -l.quantity, -d.cost_amount * l.quantity / d.base_quantity
from sal.invoice i
    join sal.invoice_line l on l.tenant_id = i.tenant_id and l.invoice_id = i.id
    join sal.delivery_line d on d.tenant_id = l.tenant_id and d.id = l.delivery_line_id
where i.status = 'POSTED';
comment on view bi.delivery_invoicing is 'Số giao (dương), số lên hóa đơn và số đảo (âm) của từng dòng giao hàng; cộng dồn tới một ngày là phần chưa lên hóa đơn';

create view bi.costing_excess with (security_invoker = true) as
select c.tenant_id, c.id as costing_run_id, c.doc_date as entry_date,
    case when c.reversal_of_id is null then c.total_excluded else -c.total_excluded end as amount
from acc.costing_run c
where c.status = 'POSTED';
comment on view bi.costing_excess is 'Chi phí sản xuất vượt mức loại khỏi giá thành, ghi thẳng 632; không thuộc mặt hàng nào';

create view bi.ledger_movement with (security_invoker = true) as
select l.tenant_id, l.id as line_id, l.journal_entry_id, e.entry_date, e.source_type, e.source_doc_type, e.source_doc_id, l.account_code,
    l.system_code, l.org_unit_id, l.debit, l.credit
from acc.journal_line l
    join acc.journal_entry e on e.tenant_id = l.tenant_id and e.id = l.journal_entry_id;
comment on view bi.ledger_movement is 'Một dòng sổ cái kèm ngày, nguồn và chứng từ của bút toán';
