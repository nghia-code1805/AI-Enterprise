-- Chênh lệch giá thành của hàng đã rời kho sau cuối tháng, theo mặt hàng (GĐ 5 lát 0b, ADR 0060, thiết kế GĐ 5 mục 4.3).
-- Bút toán COSTING_LATE chỉ ghi tổng vào 632 và 621, không nói thuộc mặt hàng nào, nên báo cáo lãi gộp theo mặt hàng cần bảng này.

create table acc.costing_run_late_variance (
    id                  uuid          primary key,
    tenant_id           uuid          not null,
    costing_run_id      uuid          not null,          -- id của acc.costing_run; không khóa ngoại vì đây không phải dòng của chứng từ
    entry_date          date          not null,          -- ngày của bút toán COSTING_LATE = ngày duyệt
    item_id             uuid          not null,          -- id của md.item
    target              text          not null check (target in ('ORDER', 'COGS')),
    production_order_id uuid,                            -- lệnh nhận chênh lệch vào 621 (ORDER); id của mfg.production_order
    amount              numeric(19,0) not null check (amount <> 0), -- đã mang dấu: phiếu đảo ghi số ngược dấu
    created_at          timestamptz   not null,
    created_by          uuid          not null,
    constraint costing_run_late_variance_target_ck check ((target = 'ORDER') = (production_order_id is not null))
);

create index costing_run_late_variance_run_idx on acc.costing_run_late_variance (tenant_id, costing_run_id);
create index costing_run_late_variance_date_idx on acc.costing_run_late_variance (tenant_id, entry_date);

alter table acc.costing_run_late_variance enable row level security;
alter table acc.costing_run_late_variance force row level security;
create policy costing_run_late_variance_tenant_isolation on acc.costing_run_late_variance
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke update, delete on acc.costing_run_late_variance from mep_app;
create trigger costing_run_late_variance_append_only before update or delete on acc.costing_run_late_variance
    for each row execute function plt.append_only();
create trigger costing_run_late_variance_forbid_truncate before truncate on acc.costing_run_late_variance
    for each statement execute function plt.append_only();

comment on table acc.costing_run_late_variance is 'Chênh lệch giá thành của hàng đã rời kho sau cuối tháng, theo mặt hàng và nơi nhận (giá vốn hoặc lệnh); chỉ thêm';
