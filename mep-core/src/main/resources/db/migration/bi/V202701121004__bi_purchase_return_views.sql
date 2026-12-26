-- Hàng trả nhà cung cấp và giảm giá trên báo cáo (ADR 0068, bổ sung lát 2b): thay hai view, cột giữ nguyên.

create or replace view bi.sales_line with (security_invoker = true) as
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
-- Hóa đơn mua lệch giá, nhà cung cấp giảm giá: phần của hàng đã xuất vào thẳng 632. Phiếu đảo tự mang dấu ngược.
select a.tenant_id, a.adjusted_on, 'PRICE_ADJUSTMENT', w.org_unit_id, null, a.item_id, 0, 0, 0, a.issued_amount
from inv.cost_adjustment a
    left join pur.supplier_invoice s on a.source_doc_type = 'SUPPLIER_INVOICE' and s.tenant_id = a.tenant_id and s.id = a.source_doc_id
    left join pur.supplier_credit_note n on a.source_doc_type = 'SUPPLIER_CREDIT_NOTE' and n.tenant_id = a.tenant_id and n.id = a.source_doc_id
    join md.warehouse w on w.tenant_id = a.tenant_id and w.id = a.warehouse_id
where (s.status = 'POSTED' or n.status = 'POSTED') and a.issued_amount <> 0
union all
-- Trả hàng nhà cung cấp: giá xuất kho lệch giá tạm của lần nhận.
select l.tenant_id, l.returned_on, 'PRICE_ADJUSTMENT', l.org_unit_id, null, l.item_id, 0, 0, 0, l.cost_amount - l.provisional_amount
from pur.purchase_return_line l
where l.cost_amount <> l.provisional_amount
union all
select l.tenant_id, m.doc_date, 'PRICE_ADJUSTMENT', l.org_unit_id, null, l.item_id, 0, 0, 0, l.provisional_amount - l.cost_amount
from pur.purchase_return_line l
    join inv.stock_move m on m.tenant_id = l.tenant_id and m.reversal_of_id = l.stock_move_id
where l.reversed and m.status = 'POSTED' and l.cost_amount <> l.provisional_amount
union all
-- Giảm công nợ do trả hàng: giá hóa đơn lệch giá tạm.
select l.tenant_id, n.doc_date, 'PRICE_ADJUSTMENT', n.org_unit_id, null, l.item_id, 0, 0, 0,
    case when n.reversal_of_id is null then l.provisional_amount - l.amount else l.amount - l.provisional_amount end
from pur.supplier_credit_note n
    join pur.supplier_credit_note_line l on l.tenant_id = n.tenant_id and l.supplier_credit_note_id = n.id
where n.kind = 'RETURN' and n.status = 'POSTED' and l.provisional_amount <> l.amount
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

create or replace view bi.stock_flow with (security_invoker = true) as
-- Kho của phiếu: kho nhận của phiếu nhập, kho đi của phiếu xuất và phiếu chuyển.
select l.tenant_id, m.doc_date as entry_date, m.move_type as kind, l.item_id, m.warehouse_id, w.org_unit_id,
    case when (m.direction = 'RECEIPT') = (m.reversal_of_id is null) then l.base_quantity else -l.base_quantity end as quantity,
    case when (m.direction = 'RECEIPT') = (m.reversal_of_id is null) then l.amount else -l.amount end as value,
    -- Trả nhà cung cấp là bớt hàng nhập, không phải hàng đã dùng hay đã bán.
    case when m.move_type = 'PURCHASE_RETURN' or (m.direction <> 'ISSUE' and m.move_type not in ('SALES_RETURN', 'MATERIAL_RETURN')) then 0
        when (m.direction = 'RECEIPT') = (m.reversal_of_id is null) then -l.amount else l.amount end as issued_value,
    case when m.direction = 'ISSUE' and m.move_type <> 'PURCHASE_RETURN' and m.reversal_of_id is null and not exists (select 1 from inv.stock_move r
        where r.tenant_id = m.tenant_id and r.reversal_of_id = m.id and r.status = 'POSTED') then m.doc_date end as issued_on,
    case when m.direction = 'RECEIPT' and m.reversal_of_id is null then m.doc_date end as received_on
from inv.stock_move m
    join inv.stock_move_line l on l.tenant_id = m.tenant_id and l.stock_move_id = m.id
    join md.warehouse w on w.tenant_id = m.tenant_id and w.id = m.warehouse_id
where m.status = 'POSTED'
union all
-- Kho đến của phiếu chuyển.
select l.tenant_id, m.doc_date, m.move_type, l.item_id, m.to_warehouse_id, w.org_unit_id,
    case when m.reversal_of_id is null then l.base_quantity else -l.base_quantity end,
    case when m.reversal_of_id is null then l.amount else -l.amount end, 0, null, null
from inv.stock_move m
    join inv.stock_move_line l on l.tenant_id = m.tenant_id and l.stock_move_id = m.id
    join md.warehouse w on w.tenant_id = m.tenant_id and w.id = m.to_warehouse_id
where m.status = 'POSTED' and m.direction = 'TRANSFER'
union all
-- Điều chỉnh giá: phần còn tồn vào giá trị tồn, phần đã xuất vào giá trị xuất.
select a.tenant_id, a.adjusted_on, 'VALUE_ADJUSTMENT', a.item_id, a.warehouse_id, w.org_unit_id, 0, a.stock_amount, a.issued_amount, null, null
from inv.cost_adjustment a
    join md.warehouse w on w.tenant_id = a.tenant_id and w.id = a.warehouse_id
union all
select l.tenant_id, c.doc_date, 'STOCK_COUNT', l.item_id, c.warehouse_id, w.org_unit_id, l.counted_quantity - l.system_quantity,
    case when l.counted_quantity > l.system_quantity then l.amount else -l.amount end, 0, null, null
from inv.stock_count c
    join inv.stock_count_line l on l.tenant_id = c.tenant_id and l.stock_count_id = c.id
    join md.warehouse w on w.tenant_id = c.tenant_id and w.id = c.warehouse_id
where c.status = 'POSTED' and l.amount is not null
union all
-- Chênh lệch giá thành của hàng đã xuất: biết mặt hàng, không biết kho. Phần còn tồn đã ở inv.cost_adjustment.
select v.tenant_id, c.doc_date, 'COSTING', v.item_id, null, null, 0, 0,
    case when c.reversal_of_id is null then v.amount else -v.amount end, null, null
from acc.costing_run_variance v
    join acc.costing_run c on c.tenant_id = v.tenant_id and c.id = v.costing_run_id
where v.target in ('ORDER', 'COGS') and c.status = 'POSTED'
union all
select v.tenant_id, v.entry_date, 'COSTING', v.item_id, null, null, 0, 0, v.amount, null, null
from acc.costing_run_late_variance v;
