-- Dữ liệu chủ: ngoại tệ và tỷ giá (ADR 0041, bước 4a). VND là đồng tiền ghi sổ cố định nên không có dòng ở đây.

create table md.currency (
    id           uuid         primary key,
    tenant_id    uuid         not null,
    code         varchar(3)   not null,             -- mã ISO 4217 viết hoa (USD, EUR, JPY), không đổi sau khi tạo
    name         varchar(100) not null,
    minor_units  smallint     not null,             -- số chữ số lẻ của loại tiền (USD 2, JPY 0), không đổi sau khi tạo
    status       text         not null,             -- ACTIVE | INACTIVE
    version      bigint       not null,
    created_at   timestamptz  not null,
    created_by   uuid         not null,
    updated_at   timestamptz  not null,
    updated_by   uuid         not null,
    constraint currency_status_ck check (status in ('ACTIVE', 'INACTIVE')),
    constraint currency_code_ck check (code ~ '^[A-Z]{3}$' and code <> 'VND'),
    constraint currency_minor_units_ck check (minor_units between 0 and 3),
    constraint currency_tenant_id_uq unique (tenant_id, id),
    constraint currency_tenant_code_uq unique (tenant_id, code)
);

comment on table md.currency is 'Ngoại tệ của tenant (ADR 0041); VND là đồng tiền ghi sổ cố định nên không có dòng. Không xóa, ngừng dùng bằng status';
comment on column md.currency.minor_units is 'Số chữ số lẻ của loại tiền (0 đến 3); số tiền ngoại tệ làm tròn HALF_UP về số lẻ này';

alter table md.currency enable row level security;
alter table md.currency force row level security;
create policy currency_tenant_isolation on md.currency
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke delete on md.currency from mep_app;

-- ---------------------------------------------------------------- md.exchange_rate

create table md.exchange_rate (
    id           uuid          primary key,
    seq          bigint        generated always as identity, -- thứ tự ghi: cùng ngày thì dòng seq lớn hơn thắng (không dựa vào id UUID v7, chỉ tăng chắc chắn trong một tiến trình)
    tenant_id    uuid          not null,
    currency_id  uuid          not null,            -- id của md.currency
    rate_date    date          not null,            -- ngày áp dụng; tra tỷ giá lấy dòng có ngày lớn nhất không sau ngày hỏi
    buy_rate     numeric(19,4) not null,            -- VND cho 1 đơn vị ngoại tệ, giá ngân hàng mua vào
    sell_rate    numeric(19,4) not null,            -- VND cho 1 đơn vị ngoại tệ, giá ngân hàng bán ra
    version      bigint        not null,
    created_at   timestamptz   not null,
    created_by   uuid          not null,
    updated_at   timestamptz   not null,
    updated_by   uuid          not null,
    constraint exchange_rate_rates_ck check (buy_rate > 0 and sell_rate >= buy_rate),
    constraint exchange_rate_tenant_id_uq unique (tenant_id, id),
    constraint exchange_rate_seq_uq unique (seq),
    constraint exchange_rate_currency_fk foreign key (tenant_id, currency_id) references md.currency (tenant_id, id)
);

create index exchange_rate_lookup_ix on md.exchange_rate (tenant_id, currency_id, rate_date desc, seq desc);

comment on table md.exchange_rate is 'Tỷ giá VND cho 1 đơn vị ngoại tệ (ADR 0041), chỉ thêm: nhập sai thì thêm dòng mới, dòng ghi sau cùng ngày thay dòng trước';
comment on column md.exchange_rate.seq is 'Thứ tự ghi (identity): dòng cùng ngày mà ghi sau thay dòng ghi trước (sửa tỷ giá nhập sai), như plt.legal_param';
comment on column md.exchange_rate.buy_rate is 'VND cho 1 đơn vị ngoại tệ, scale 4 (Amounts.EXCHANGE_RATE_SCALE); dùng cho số dư tài sản khi đánh giá lại';
comment on column md.exchange_rate.sell_rate is 'VND cho 1 đơn vị ngoại tệ, scale 4; dùng cho số dư nợ phải trả khi đánh giá lại';

alter table md.exchange_rate enable row level security;
alter table md.exchange_rate force row level security;
create policy exchange_rate_tenant_isolation on md.exchange_rate
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke update, delete on md.exchange_rate from mep_app;
create trigger exchange_rate_append_only before update or delete on md.exchange_rate
    for each row execute function plt.append_only();
create trigger exchange_rate_forbid_truncate before truncate on md.exchange_rate
    for each statement execute function plt.append_only();
