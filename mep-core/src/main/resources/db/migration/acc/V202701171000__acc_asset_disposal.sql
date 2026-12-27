-- Ghi giảm tài sản cố định và chi phí chờ phân bổ (ADR 0070, bổ sung lát 4 phần 4a) — module accounting, schema acc.
--   asset_disposal       chứng từ ghi giảm: thanh lý, nhượng bán, mất hoặc hỏng; duyệt đủ cấp thì ghi sổ và đóng thẻ
--   asset_disposal_line  mỗi thẻ một dòng: thẻ tài sản cố định hoặc thẻ 242, kèm số của thẻ lúc tính

create table acc.asset_disposal (
    id                 uuid          primary key,
    tenant_id          uuid          not null,
    org_unit_id        uuid          not null,          -- pháp nhân/chi nhánh lập chứng từ; id của md.org_unit, không khóa ngoại
    doc_date           date          not null,          -- ngày ghi giảm = ngày hạch toán
    doc_no             varchar(30),                     -- GGTS-<năm>-<6 chữ số>, cấp KHI DUYỆT (ADR 0025); null khi còn nháp
    status             text          not null default 'DRAFT'
                       check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id     uuid,                            -- chứng từ ghi giảm bị đảo, nếu đây là phiếu đảo
    retention_class    varchar(4)    not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until    date,
    content_hash       char(64),
    kind               varchar(10)   not null,
    reason             varchar(1000) not null,
    minutes_no         varchar(50)   not null,          -- số biên bản thanh lý, kiểm kê
    minutes_date       date          not null,
    total_initial      numeric(19,0) not null,          -- tổng nguyên giá và tổng số tiền ban đầu của thẻ 242; chọn luồng duyệt
    total_depreciation numeric(19,0) not null,          -- khấu hao còn thiếu ghi trong chứng từ này
    total_written_off  numeric(19,0) not null,          -- giá trị còn lại của tài sản và phần 242 chưa phân bổ
    version            bigint        not null,
    created_at         timestamptz   not null,
    created_by         uuid          not null,
    updated_at         timestamptz   not null,
    updated_by         uuid          not null,
    constraint asset_disposal_kind_ck check (kind in ('SCRAP', 'SALE', 'LOSS')),
    constraint asset_disposal_total_ck check (total_initial > 0 and total_depreciation >= 0 and total_written_off >= 0),
    constraint asset_disposal_not_own_reversal_ck check (reversal_of_id is null or reversal_of_id <> id),
    constraint asset_disposal_tenant_id_uq unique (tenant_id, id),
    constraint asset_disposal_reversal_fk foreign key (tenant_id, reversal_of_id) references acc.asset_disposal (tenant_id, id)
);

create unique index asset_disposal_doc_no_uq on acc.asset_disposal (tenant_id, doc_no) where doc_no is not null;
-- Không phải index một phần: vừa phục vụ khóa ngoại, vừa chặn hai phiếu đảo cho một chứng từ (null không trùng nhau).
create unique index asset_disposal_reversal_uq on acc.asset_disposal (tenant_id, reversal_of_id);
create index asset_disposal_date_idx on acc.asset_disposal (tenant_id, doc_date);

alter table acc.asset_disposal enable row level security;
alter table acc.asset_disposal force row level security;
create policy asset_disposal_tenant_isolation on acc.asset_disposal
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

create trigger asset_disposal_forbid_delete before delete on acc.asset_disposal
    for each row execute function plt.forbid_delete_unless_draft();
create trigger asset_disposal_forbid_change_when_posted before update on acc.asset_disposal
    for each row execute function plt.forbid_change_when_posted();
create trigger asset_disposal_forbid_status_regression before update on acc.asset_disposal
    for each row execute function plt.forbid_status_regression();

comment on table acc.asset_disposal is 'Chứng từ ghi giảm tài sản cố định và chi phí chờ phân bổ: tự ghi nốt khấu hao tới tháng ghi giảm, đưa giá trị còn lại ra khỏi sổ và đóng thẻ (ADR 0070)';
comment on column acc.asset_disposal.kind is 'SCRAP: thanh lý; SALE: nhượng bán; LOSS: mất hoặc hỏng';

create table acc.asset_disposal_line (
    id                  uuid          primary key,
    tenant_id           uuid          not null,
    asset_disposal_id   uuid          not null,
    line_no             integer       not null,
    fixed_asset_id      uuid,
    deferred_expense_id uuid,
    initial_amount      numeric(19,0) not null,          -- nguyên giá, hoặc tổng số tiền của thẻ 242
    accumulated_before  numeric(19,0) not null,          -- hao mòn, hoặc số đã phân bổ của thẻ lúc tính; duyệt chỉ qua khi thẻ vẫn đúng số này
    depreciation_amount numeric(19,0) not null,          -- khấu hao còn thiếu tới hết tháng ghi giảm; thẻ 242 luôn 0
    written_off_amount  numeric(19,0) not null,          -- phần còn lại ra khỏi sổ
    write_off_account   varchar(20)   not null,          -- 811, 1381, hoặc tài khoản chi phí của thẻ 242
    card_account        varchar(20)   not null,          -- 211, 213 hoặc 242
    accumulated_account varchar(20),                     -- 214; trống với thẻ 242
    expense_account     varchar(20)   not null,          -- tài khoản chi phí khấu hao, phân bổ của thẻ
    org_unit_id         uuid          not null,          -- bộ phận của thẻ
    version             bigint        not null,
    created_at          timestamptz   not null,
    created_by          uuid          not null,
    updated_at          timestamptz   not null,
    updated_by          uuid          not null,
    constraint asset_disposal_line_card_ck check (
        (fixed_asset_id is not null and deferred_expense_id is null and accumulated_account is not null)
        or (fixed_asset_id is null and deferred_expense_id is not null and accumulated_account is null and depreciation_amount = 0)),
    constraint asset_disposal_line_amount_ck check (
        initial_amount > 0 and accumulated_before >= 0 and depreciation_amount >= 0 and written_off_amount >= 0),
    constraint asset_disposal_line_line_no_ck check (line_no > 0),
    constraint asset_disposal_line_disposal_fk
        foreign key (tenant_id, asset_disposal_id) references acc.asset_disposal (tenant_id, id),
    constraint asset_disposal_line_asset_fk
        foreign key (tenant_id, fixed_asset_id) references acc.fixed_asset (tenant_id, id),
    constraint asset_disposal_line_expense_fk
        foreign key (tenant_id, deferred_expense_id) references acc.deferred_expense (tenant_id, id)
);

create unique index asset_disposal_line_no_uq on acc.asset_disposal_line (tenant_id, asset_disposal_id, line_no);
create index asset_disposal_line_asset_idx on acc.asset_disposal_line (tenant_id, fixed_asset_id);
create index asset_disposal_line_expense_idx on acc.asset_disposal_line (tenant_id, deferred_expense_id);

alter table acc.asset_disposal_line enable row level security;
alter table acc.asset_disposal_line force row level security;
create policy asset_disposal_line_tenant_isolation on acc.asset_disposal_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Đầu đã ghi sổ thì dòng không thêm, không sửa, không xóa (MEP02).
create trigger asset_disposal_line_forbid_change_when_header_posted
    before insert or update or delete on acc.asset_disposal_line
    for each row execute function plt.forbid_line_change_when_header_posted('acc.asset_disposal', 'asset_disposal_id');

comment on table acc.asset_disposal_line is 'Dòng của chứng từ ghi giảm: một thẻ tài sản cố định hoặc một thẻ 242, số của thẻ lúc tính và tài khoản nhận giá trị còn lại (ADR 0070)';

-- Thẻ tài sản: thêm "đã ghi giảm".
alter table acc.fixed_asset
    add column disposed_on date,
    add column disposal_id uuid;
alter table acc.fixed_asset
    drop constraint fixed_asset_status_ck,
    add constraint fixed_asset_status_ck check (status in ('ACTIVE', 'CANCELLED', 'DISPOSED')),
    add constraint fixed_asset_disposed_ck check ((status = 'DISPOSED') = (disposed_on is not null)
        and (disposed_on is null) = (disposal_id is null));
comment on column acc.fixed_asset.status is 'ACTIVE: đang dùng, vào bảng khấu hao; CANCELLED: hóa đơn mua sinh ra thẻ đã bị đảo; DISPOSED: đã ghi giảm (thanh lý, nhượng bán, mất)';
comment on column acc.fixed_asset.disposal_id is 'Chứng từ ghi giảm đang có hiệu lực của thẻ; đảo chứng từ đó thì trống lại. Không khóa ngoại: dòng chứng từ đã trỏ về thẻ';

-- Thẻ 242: chưa có trạng thái; thẻ cũ đều đang dùng.
alter table acc.deferred_expense
    add column status      varchar(20) not null default 'ACTIVE',
    add column ended_on    date,
    add column disposal_id uuid;
alter table acc.deferred_expense
    add constraint deferred_expense_status_ck check (status in ('ACTIVE', 'ENDED')),
    add constraint deferred_expense_ended_ck check ((status = 'ENDED') = (ended_on is not null)
        and (ended_on is null) = (disposal_id is null));
comment on column acc.deferred_expense.status is 'ACTIVE: vào bảng phân bổ; ENDED: đã kết thúc sớm bằng chứng từ ghi giảm (ADR 0070)';
comment on column acc.deferred_expense.disposal_id is 'Chứng từ ghi giảm đang có hiệu lực của thẻ; đảo chứng từ đó thì trống lại. Không khóa ngoại: dòng chứng từ đã trỏ về thẻ';
