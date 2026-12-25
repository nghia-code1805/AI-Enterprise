-- View của báo cáo tồn kho, sản xuất và dòng tiền (GĐ 5 lát 1a, ADR 0060, thiết kế GĐ 5 mục 5–8). Chỉ lấy chứng từ đã ghi sổ.

-- Trang tổng quan lọc phần đã giao chưa lên hóa đơn theo đơn vị; cột mới phải đứng cuối.
create or replace view bi.delivery_invoicing with (security_invoker = true) as
select d.tenant_id, d.id as delivery_line_id, d.delivered_on as entry_date, d.item_id, d.base_quantity as quantity, d.cost_amount as cost,
    d.org_unit_id
from sal.delivery_line d
union all
select d.tenant_id, d.id, m.doc_date, d.item_id, -d.base_quantity, -d.cost_amount, d.org_unit_id
from sal.delivery_line d
    join inv.stock_move m on m.tenant_id = d.tenant_id and m.reversal_of_id = d.stock_move_id
where d.reversed and m.status = 'POSTED'
union all
select l.tenant_id, l.delivery_line_id, i.einvoice_date, l.item_id, -l.quantity, -d.cost_amount * l.quantity / d.base_quantity, d.org_unit_id
from sal.invoice i
    join sal.invoice_line l on l.tenant_id = i.tenant_id and l.invoice_id = i.id
    join sal.delivery_line d on d.tenant_id = l.tenant_id and d.id = l.delivery_line_id
where i.status = 'POSTED';

create view bi.stock_on_hand with (security_invoker = true) as
select b.tenant_id, b.item_id, b.warehouse_id, w.org_unit_id, b.quantity, b.value
from inv.stock_balance b
    join md.warehouse w on w.tenant_id = b.tenant_id and w.id = b.warehouse_id;
comment on view bi.stock_on_hand is 'Tồn hiện tại theo mặt hàng và kho';

-- Dấu của từng nhánh phải giống StockLedger.valuesAt: tồn ở một ngày = tồn hiện tại trừ mọi dòng sau ngày đó.
create view bi.stock_flow with (security_invoker = true) as
-- Kho của phiếu: kho nhận của phiếu nhập, kho đi của phiếu xuất và phiếu chuyển.
select l.tenant_id, m.doc_date as entry_date, m.move_type as kind, l.item_id, m.warehouse_id, w.org_unit_id,
    case when (m.direction = 'RECEIPT') = (m.reversal_of_id is null) then l.base_quantity else -l.base_quantity end as quantity,
    case when (m.direction = 'RECEIPT') = (m.reversal_of_id is null) then l.amount else -l.amount end as value,
    case when m.direction <> 'ISSUE' and m.move_type not in ('SALES_RETURN', 'MATERIAL_RETURN') then 0
        when (m.direction = 'RECEIPT') = (m.reversal_of_id is null) then -l.amount else l.amount end as issued_value,
    case when m.direction = 'ISSUE' and m.reversal_of_id is null and not exists (select 1 from inv.stock_move r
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
comment on view bi.stock_flow is 'Mỗi lần tồn tăng, giảm hoặc đổi giá trị; issued_value là phần tính vào giá trị xuất của vòng quay tồn kho';

create view bi.production_order with (security_invoker = true) as
select o.tenant_id, o.id, o.org_unit_id, o.item_id, o.start_date, o.due_date, o.quantity, o.received_quantity
from mfg.production_order o
where o.status = 'APPROVED' and o.closed_on is null;
comment on view bi.production_order is 'Lệnh sản xuất đang mở';

create view bi.operation_output with (security_invoker = true) as
select l.tenant_id, r.doc_date as entry_date, r.org_unit_id, l.production_order_id, o.item_id, p.op_no, p.name as operation_name,
    p.work_center_id, c.code as work_center_code, c.name as work_center_name,
    s.sign * l.good_quantity as good_quantity, s.sign * l.rejected_quantity as rejected_quantity,
    s.sign * l.machine_hours as machine_hours,
    s.sign * p.machine_hours * (l.good_quantity + l.rejected_quantity) as standard_machine_hours
from mfg.operation_report r
    join mfg.operation_report_line l on l.tenant_id = r.tenant_id and l.operation_report_id = r.id
    join mfg.production_order o on o.tenant_id = l.tenant_id and o.id = l.production_order_id
    join mfg.production_order_operation p on p.tenant_id = l.tenant_id and p.id = l.production_order_operation_id
    join mfg.work_center c on c.tenant_id = p.tenant_id and c.id = p.work_center_id
    cross join lateral (select case when r.reversal_of_id is null then 1 else -1 end as sign) s
where r.status = 'POSTED';
comment on view bi.operation_output is 'Một dòng phiếu báo công đoạn đã ghi sổ; phiếu đảo mang dấu âm';

create view bi.labor_cost with (security_invoker = true) as
select s.tenant_id, c.doc_date as entry_date, s.workshop_id as org_unit_id, s.production_order_id, s.item_id,
    case when c.reversal_of_id is null then s.labor_cost else -s.labor_cost end as labor_cost,
    case when c.reversal_of_id is null then s.received_quantity else -s.received_quantity end as received_quantity
from acc.costing_run c
    join acc.cost_sheet s on s.tenant_id = c.tenant_id and s.costing_run_id = c.id
where c.status = 'POSTED';
comment on view bi.labor_cost is 'Chi phí 622 chia cho một lệnh và số nhập kho của lệnh trong một tháng giá thành; phiếu đảo mang dấu âm';

create view bi.cash_account with (security_invoker = true) as
select a.tenant_id, a.id, a.code, a.name, a.kind, a.ledger_account_code, a.org_unit_id, a.status
from fin.cash_account a;
comment on view bi.cash_account is 'Quỹ: mã, tên, số hiệu sổ cái; không có số tài khoản ngân hàng';

-- Số dư đầu kỳ tính vào ngày trước ngày chuyển đổi, như báo cáo tài chính. Phần chuyển giữa các tài khoản tiền của một bút toán là số nhỏ hơn
-- giữa tổng Nợ và tổng Có của các dòng tiền, chia theo tỷ lệ cho từng dòng. entry_date nằm trong "partition by" để điều kiện ngày được đẩy xuống.
create view bi.cash_line with (security_invoker = true) as
select t.tenant_id, t.line_id, t.journal_entry_id, t.entry_date, t.source_type, t.source_doc_type, t.source_doc_id, t.org_unit_id,
    t.account_code, coalesce(own.id, sole.id) as cash_account_id, t.debit, t.credit,
    case when t.source_type = 'OPENING' or t.debit = 0 then 0
        else t.debit * least(t.entry_debit, t.entry_credit) / t.entry_debit end as internal_in,
    case when t.source_type = 'OPENING' or t.credit = 0 then 0
        else t.credit * least(t.entry_debit, t.entry_credit) / t.entry_credit end as internal_out
from (
    select l.tenant_id, l.id as line_id, l.journal_entry_id,
        case when e.source_type = 'OPENING' then e.entry_date - 1 else e.entry_date end as entry_date,
        e.source_type, e.source_doc_type, e.source_doc_id, coalesce(l.org_unit_id, e.org_unit_id) as org_unit_id, l.account_code, l.debit, l.credit,
        sum(l.debit) over entry as entry_debit, sum(l.credit) over entry as entry_credit
    from acc.journal_line l
        join acc.journal_entry e on e.tenant_id = l.tenant_id and e.id = l.journal_entry_id
    where l.system_code in ('111', '112', '113')
    window entry as (partition by l.tenant_id, l.journal_entry_id,
        case when e.source_type = 'OPENING' then e.entry_date - 1 else e.entry_date end)
) t
    left join fin.receipt r on t.source_doc_type = 'RECEIPT' and r.tenant_id = t.tenant_id and r.id = t.source_doc_id
    left join fin.payment p on t.source_doc_type = 'PAYMENT' and p.tenant_id = t.tenant_id and p.id = t.source_doc_id
    left join fin.cash_account own on own.tenant_id = t.tenant_id and own.id = coalesce(r.cash_account_id, p.cash_account_id)
        and own.ledger_account_code = t.account_code
    left join (select a.tenant_id, a.ledger_account_code, min(a.id::text)::uuid as id
        from fin.cash_account a group by a.tenant_id, a.ledger_account_code having count(*) = 1) sole
        on sole.tenant_id = t.tenant_id and sole.ledger_account_code = t.account_code;
comment on view bi.cash_line is 'Một dòng sổ cái của tài khoản tiền; quỹ trống khi nhiều quỹ dùng chung số hiệu và bút toán không từ phiếu thu, chi';

create view bi.open_item with (security_invoker = true) as
select i.tenant_id, i.id, i.org_unit_id, i.system_code, i.side, i.partner_type, i.partner_id, i.doc_date, i.due_date, i.open_amount
from acc.open_item i
where i.status = 'OPEN';
comment on view bi.open_item is 'Khoản công nợ còn mở của 131 và 331';
