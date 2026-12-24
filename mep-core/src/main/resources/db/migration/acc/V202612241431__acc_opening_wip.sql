-- Chi phí dở dang đầu kỳ theo lệnh (thiết kế GĐ 3 mục 10): phần thứ năm của chứng từ số dư đầu kỳ.

create table acc.opening_balance_wip_line (
    id                  uuid          primary key,
    tenant_id           uuid          not null,
    opening_balance_id  uuid          not null,
    line_no             integer       not null,
    production_order_id uuid          not null,           -- id của mfg.production_order, không khóa ngoại
    account_code        varchar(20)   not null,           -- 154…
    material_amount     numeric(19,0) not null,
    labor_amount        numeric(19,0) not null,
    overhead_amount     numeric(19,0) not null,
    version             bigint        not null,
    created_at          timestamptz   not null,
    created_by          uuid          not null,
    updated_at          timestamptz   not null,
    updated_by          uuid          not null,
    constraint opening_balance_wip_line_amount_ck check (
        material_amount >= 0 and labor_amount >= 0 and overhead_amount >= 0
        and material_amount + labor_amount + overhead_amount > 0),
    constraint opening_balance_wip_line_line_no_ck check (line_no > 0),
    constraint opening_balance_wip_line_header_fk
        foreign key (tenant_id, opening_balance_id) references acc.opening_balance (tenant_id, id)
);

create unique index opening_balance_wip_line_no_uq on acc.opening_balance_wip_line (tenant_id, opening_balance_id, line_no);
create unique index opening_balance_wip_line_order_uq on acc.opening_balance_wip_line (tenant_id, opening_balance_id, production_order_id);

alter table acc.opening_balance_wip_line enable row level security;
alter table acc.opening_balance_wip_line force row level security;
create policy opening_balance_wip_line_tenant_isolation on acc.opening_balance_wip_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger opening_balance_wip_line_forbid_change_when_header_posted
    before insert or update or delete on acc.opening_balance_wip_line
    for each row execute function plt.forbid_line_change_when_header_posted('acc.opening_balance', 'opening_balance_id');

comment on table acc.opening_balance_wip_line is 'Chi phí dở dang đầu kỳ của từng lệnh sản xuất: cộng giá trị bán thành phẩm tồn đầu kỳ phải bằng số dư 154; ba phần là dở dang đầu của tháng giá thành đầu tiên (thiết kế GĐ 3 mục 10)';
