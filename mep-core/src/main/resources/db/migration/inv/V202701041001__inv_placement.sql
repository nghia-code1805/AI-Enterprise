-- Kho nâng cao (GĐ 5 lát 5a, ADR 0046 mục "Cập nhật 2026-12-26", thiết kế lát 5 mục 2).
--
-- inv.bin_transfer: hàng đổi vị trí trong cùng một kho; tồn, giá trị và lớp giá của kho không đổi nên không phải phiếu kho.
-- inv.item_warehouse_setting: ô cố định, tồn tối thiểu và số ngày báo trước hạn dùng của một mặt hàng ở một kho.
-- inv.stock_move_line.lot_issue: dòng xuất đã lấy lô khác lô đáng lẽ phải lấy trước.

create table inv.bin_transfer (
    id               uuid          primary key,
    tenant_id        uuid          not null,
    batch_id         uuid          not null,             -- các dòng của một lần gửi
    warehouse_id     uuid          not null,             -- id của md.warehouse, không khóa ngoại
    item_id          uuid          not null,
    lot_id           uuid,
    from_location_id uuid,                               -- trống là hàng chưa xếp ô
    to_location_id   uuid,
    quantity         numeric(19,4) not null check (quantity > 0), -- đơn vị cơ sở
    note             varchar(500),
    created_at       timestamptz   not null,
    created_by       uuid          not null,
    constraint bin_transfer_lot_fk foreign key (tenant_id, lot_id) references inv.lot (tenant_id, id),
    constraint bin_transfer_places_ck check (from_location_id is distinct from to_location_id)
);
create index bin_transfer_warehouse_idx on inv.bin_transfer (tenant_id, warehouse_id, created_at);
create index bin_transfer_item_idx on inv.bin_transfer (tenant_id, item_id, created_at);
create index bin_transfer_lot_idx on inv.bin_transfer (tenant_id, lot_id);
alter table inv.bin_transfer enable row level security;
alter table inv.bin_transfer force row level security;
create policy bin_transfer_tenant_isolation on inv.bin_transfer
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke update, delete, truncate on inv.bin_transfer from mep_app;
create trigger bin_transfer_append_only before update or delete on inv.bin_transfer
    for each row execute function plt.append_only();
create trigger bin_transfer_forbid_truncate before truncate on inv.bin_transfer
    for each statement execute function plt.append_only();
comment on table inv.bin_transfer is 'Chuyển ô trong cùng kho (ADR 0046): một người làm, có hiệu lực ngay, không đổi giá trị; chỉ thêm';

create table inv.item_warehouse_setting (
    id                  uuid          primary key,
    tenant_id           uuid          not null,
    item_id             uuid          not null,          -- id của md.item, không khóa ngoại
    warehouse_id        uuid          not null,
    fixed_location_id   uuid,
    min_quantity        numeric(19,4) check (min_quantity > 0), -- đơn vị cơ sở; trống là không cảnh báo
    expiry_warning_days integer       check (expiry_warning_days between 0 and 3650),
    version             bigint        not null,
    created_at          timestamptz   not null,
    created_by          uuid          not null,
    updated_at          timestamptz   not null,
    updated_by          uuid          not null
);
create unique index item_warehouse_setting_uq on inv.item_warehouse_setting (tenant_id, item_id, warehouse_id);
create index item_warehouse_setting_warehouse_idx on inv.item_warehouse_setting (tenant_id, warehouse_id);
create index item_warehouse_setting_location_idx on inv.item_warehouse_setting (tenant_id, fixed_location_id)
    where fixed_location_id is not null;
alter table inv.item_warehouse_setting enable row level security;
alter table inv.item_warehouse_setting force row level security;
create policy item_warehouse_setting_tenant_isolation on inv.item_warehouse_setting
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke delete on inv.item_warehouse_setting from mep_app;
comment on table inv.item_warehouse_setting is 'Ô cố định, tồn tối thiểu, số ngày báo trước hạn dùng của mặt hàng ở một kho; khác tồn an toàn của MRP (mfg.item_planning)';

alter table inv.stock_move_line add column lot_issue text
    constraint stock_move_line_lot_issue_ck check (lot_issue in ('SKIPPED_EARLIER', 'EXPIRED'));
alter table inv.stock_move_line add column skipped_lot_id uuid;
alter table inv.stock_move_line add constraint stock_move_line_skipped_lot_fk
    foreign key (tenant_id, skipped_lot_id) references inv.lot (tenant_id, id);
alter table inv.stock_move_line add constraint stock_move_line_skipped_lot_ck
    check ((lot_issue is not distinct from 'SKIPPED_EARLIER') = (skipped_lot_id is not null));
create index stock_move_line_skipped_lot_idx on inv.stock_move_line (tenant_id, skipped_lot_id);
create index stock_move_line_lot_issue_idx on inv.stock_move_line (tenant_id, stock_move_id) where lot_issue is not null;
comment on column inv.stock_move_line.lot_issue is 'Hệ thống ghi lúc ghi sổ phiếu xuất: SKIPPED_EARLIER còn lô phải lấy trước, EXPIRED lô đã hết hạn; không vào mã băm của phiếu';

-- Phần hàng phiếu chưa ghi sổ đã nhắm tới: gợi ý và chuyển ô hỏi mỗi lần, phiếu đã ghi sổ thì rất nhiều.
create index stock_move_open_idx on inv.stock_move (tenant_id, warehouse_id) where status <> 'POSTED';
