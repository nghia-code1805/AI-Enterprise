-- Sổ tenant plt.tenant (ADR 0021) — module platform, schema plt.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md, docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.
--
-- plt.tenant là bảng THEO TENANT (không phải global): dòng của tenant có id = tenant_id, nên một tenant chỉ đọc được dòng của
-- chính nó. Đăng ký tenant, đổi trạng thái và liệt kê đứng ngoài mọi tenant, đi qua hàm SECURITY DEFINER (ADR 0016).

create table plt.tenant (
    id                 uuid         primary key,        -- chính là tenant_id của mọi bảng khác; UUID v7 do ứng dụng sinh (ADR 0010)
    tenant_id          uuid         not null,           -- luôn bằng id (check bên dưới), để dùng policy RLS chuẩn
    code               varchar(50)  not null,           -- mã ngắn duy nhất toàn hệ thống: chữ thường, số, gạch ngang
    name               varchar(200) not null,
    status             text         not null,           -- ACTIVE | SUSPENDED
    plan_code          varchar(50)  not null,           -- gói thuê bao (nhãn; hạn mức theo gói chưa làm)
    initial_admin_id   uuid,                            -- sub của tài khoản Keycloak của quản trị viên đầu tiên (dùng một lần lúc khởi tạo)
    initial_admin_name varchar(200),
    provisioned_at     timestamptz,                     -- null: worker chưa khởi tạo xong (vai trò mẫu, quản trị viên đầu tiên)
    version            bigint       not null,
    created_at         timestamptz  not null,
    created_by         uuid         not null,
    updated_at         timestamptz  not null,
    updated_by         uuid         not null,
    constraint tenant_tenant_id_is_id_ck check (tenant_id = id),
    constraint tenant_status_ck check (status in ('ACTIVE', 'SUSPENDED')),
    constraint tenant_code_format_ck check (code ~ '^[a-z0-9][a-z0-9-]{0,48}[a-z0-9]$'),
    constraint tenant_initial_admin_ck check ((initial_admin_id is null) = (initial_admin_name is null))
);

create unique index tenant_code_uq on plt.tenant (code);

-- Job khởi tạo tìm tenant ACTIVE chưa khởi tạo mà không quét cả bảng.
create index tenant_to_provision_idx on plt.tenant (id) where provisioned_at is null and status = 'ACTIVE';

comment on table plt.tenant is 'Doanh nghiệp thuê (tenant): mã, tên, trạng thái hoạt động, gói thuê bao; id chính là tenant_id; mỗi tenant chỉ thấy dòng của mình (RLS); đăng ký và đổi trạng thái qua hàm SECURITY DEFINER, không xóa (ADR 0021)';
comment on column plt.tenant.tenant_id is 'Luôn bằng id (ràng buộc tenant_tenant_id_is_id_ck); có để policy RLS chuẩn dùng được';
comment on column plt.tenant.code is 'Mã ngắn duy nhất toàn hệ thống (chữ thường, số, gạch ngang), bên vận hành dùng để nhận diện';
comment on column plt.tenant.status is 'ACTIVE: dùng được; SUSPENDED: tạm ngưng, mọi request của người dùng bị từ chối MEP-PLT-TENANT-INACTIVE';
comment on column plt.tenant.initial_admin_id is 'sub của tài khoản Keycloak (đã mang tenant_id) sẽ thành Quản trị doanh nghiệp đầu tiên khi khởi tạo; không khóa ngoại';
comment on column plt.tenant.provisioned_at is 'Lúc worker khởi tạo xong tenant (vai trò mẫu, quản trị viên đầu tiên); null: chưa khởi tạo';

alter table plt.tenant enable row level security;
alter table plt.tenant force row level security;
create policy tenant_tenant_isolation on plt.tenant
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Nhật ký đăng ký và đổi trạng thái: SQL thuần của hàm SECURITY DEFINER không đi qua @AuditTrail. Bảng chỉ thêm dòng
-- (thời điểm = created_at, người thực hiện = actor), nên không có version, updated_*.
create table plt.tenant_event (
    id         uuid         primary key,
    tenant_id  uuid         not null,
    event_type text         not null,                   -- REGISTERED | SUSPENDED | REACTIVATED
    actor      varchar(100) not null,                   -- client dịch vụ của bên vận hành (azp), dạng chữ
    reason     text,                                    -- lý do tạm ngưng
    created_at timestamptz  not null,
    created_by uuid         not null,
    constraint tenant_event_type_ck check (event_type in ('REGISTERED', 'SUSPENDED', 'REACTIVATED'))
);

create index tenant_event_tenant_idx on plt.tenant_event (tenant_id, created_at);

comment on table plt.tenant_event is 'Nhật ký đăng ký và đổi trạng thái của tenant do bên vận hành thực hiện (chỉ thêm dòng, không sửa, không xóa; ADR 0021)';
comment on column plt.tenant_event.actor is 'Client dịch vụ của bên vận hành đã thực hiện (azp của token), không phải người dùng của tenant';

alter table plt.tenant_event enable row level security;
alter table plt.tenant_event force row level security;
create policy tenant_event_tenant_isolation on plt.tenant_event
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

revoke insert, truncate, update, delete on plt.tenant_event from mep_app;

create trigger tenant_event_append_only
    before update or delete on plt.tenant_event
    for each row execute function plt.append_only();
create trigger tenant_event_append_only_truncate
    before truncate on plt.tenant_event
    for each statement execute function plt.append_only();

-- Không xóa tenant (dữ liệu kế toán phải giữ, mục 12): ứng dụng không có quyền xóa và không cần.
revoke insert, update, truncate, delete on plt.tenant from mep_app;
-- Ghi sổ tenant (đăng ký, đổi trạng thái) chỉ qua hàm SECURITY DEFINER bên dưới; ứng dụng chỉ được đánh dấu khởi tạo xong
-- (job tenant-provisioning cập nhật qua JPA: provisioned_at, version và dấu vết sửa).
grant update (provisioned_at, version, updated_at, updated_by) on plt.tenant to mep_app;

-- mep_cross_tenant bỏ qua RLS: chỉ cấp đúng thứ các hàm bên dưới cần.
grant select, insert, update on plt.tenant to mep_cross_tenant;
grant insert on plt.tenant_event to mep_cross_tenant;

-- Hàm tạo và thay trong khối set role ... reset role để chủ là mep_cross_tenant (ADR 0016).
set role mep_cross_tenant;

-- Đăng ký tenant mới (ACTIVE, chưa khởi tạo) và ghi sự kiện REGISTERED. Trả id. Trùng mã: lỗi unique_violation (23505), không ghi gì.
-- Thời điểm và người ghi do người gọi truyền (Clock, danh tính hệ thống), không dùng now().
create function plt.register_tenant(
    p_id uuid, p_code text, p_name text, p_plan text, p_admin_id uuid, p_admin_name text,
    p_actor text, p_event_id uuid, p_by uuid, p_now timestamptz)
    returns uuid
    language plpgsql
    security definer
    set search_path = pg_catalog, pg_temp
as $function$
begin
    -- Chỉ chạy ngoài phạm vi tenant (request của client vận hành không có tenant): request của người dùng một tenant, dù bị chiếm,
    -- không đăng ký được tenant mới.
    if nullif(current_setting('app.tenant_id', true), '') is not null then
        raise exception 'Chỉ bên vận hành (ngoài phạm vi tenant) được đăng ký tenant' using errcode = '42501';
    end if;
    insert into plt.tenant (id, tenant_id, code, name, status, plan_code, initial_admin_id, initial_admin_name,
                            version, created_at, created_by, updated_at, updated_by)
    values (p_id, p_id, p_code, p_name, 'ACTIVE', p_plan, p_admin_id, p_admin_name, 0, p_now, p_by, p_now, p_by);
    insert into plt.tenant_event (id, tenant_id, event_type, actor, reason, created_at, created_by)
    values (p_event_id, p_id, 'REGISTERED', p_actor, null, p_now, p_by);
    return p_id;
end
$function$;

revoke all on function plt.register_tenant(uuid, text, text, text, uuid, text, text, uuid, uuid, timestamptz) from public;
grant execute on function plt.register_tenant(uuid, text, text, text, uuid, text, text, uuid, uuid, timestamptz) to mep_app;
comment on function plt.register_tenant(uuid, text, text, text, uuid, text, text, uuid, uuid, timestamptz) is 'Đăng ký tenant ACTIVE chưa khởi tạo và ghi plt.tenant_event REGISTERED, trả id; trùng mã là unique_violation; SECURITY DEFINER chủ mep_cross_tenant (ADR 0021)';

-- Đổi trạng thái tenant sang p_status (ACTIVE | SUSPENDED), ghi sự kiện, tăng version. Trả 1 nếu đổi, 0 nếu đã ở trạng thái đó;
-- không có tenant: ném no_data_found (P0002). Khóa dòng tenant trong lúc đổi để hai lệnh đồng thời không ghi hai sự kiện.
create function plt.set_tenant_status(
    p_id uuid, p_status text, p_reason text, p_actor text, p_event_id uuid, p_by uuid, p_now timestamptz)
    returns integer
    language plpgsql
    security definer
    set search_path = pg_catalog, pg_temp
as $function$
declare
    v_status text;
begin
    if nullif(current_setting('app.tenant_id', true), '') is not null then
        raise exception 'Chỉ bên vận hành (ngoài phạm vi tenant) được đổi trạng thái tenant' using errcode = '42501';
    end if;
    select t.status into v_status from plt.tenant t where t.id = p_id for update;
    if not found then
        raise exception 'Không có tenant' using errcode = 'P0002';
    end if;
    if v_status = p_status then
        return 0;
    end if;
    update plt.tenant set status = p_status, version = version + 1, updated_at = p_now, updated_by = p_by where id = p_id;
    insert into plt.tenant_event (id, tenant_id, event_type, actor, reason, created_at, created_by)
    values (p_event_id, p_id, case p_status when 'SUSPENDED' then 'SUSPENDED' else 'REACTIVATED' end, p_actor, p_reason, p_now, p_by);
    return 1;
end
$function$;

revoke all on function plt.set_tenant_status(uuid, text, text, text, uuid, uuid, timestamptz) from public;
grant execute on function plt.set_tenant_status(uuid, text, text, text, uuid, uuid, timestamptz) to mep_app;
comment on function plt.set_tenant_status(uuid, text, text, text, uuid, uuid, timestamptz) is 'Đặt trạng thái tenant (ACTIVE | SUSPENDED), ghi plt.tenant_event, tăng version; trả 1 đã đổi, 0 đã ở trạng thái đó, P0002 khi không có tenant; SECURITY DEFINER chủ mep_cross_tenant (ADR 0021)';

-- Liệt kê tối đa p_batch id tenant ACTIVE có id lớn hơn p_after (phân trang khóa theo id; p_after null: từ đầu). Chỉ trả id.
create function plt.list_active_tenants(p_after uuid, p_batch integer)
    returns setof uuid
    language sql
    stable
    security definer
    set search_path = pg_catalog, pg_temp
as $function$
    select t.id from plt.tenant t
    where t.status = 'ACTIVE' and (p_after is null or t.id > p_after)
    order by t.id
    limit least(greatest(p_batch, 1), 1000)
$function$;

revoke all on function plt.list_active_tenants(uuid, integer) from public;
grant execute on function plt.list_active_tenants(uuid, integer) to mep_app;
comment on function plt.list_active_tenants(uuid, integer) is 'Id của tối đa p_batch (kẹp 1..1000) tenant ACTIVE sau p_after, theo id; chỉ trả id; SECURITY DEFINER chủ mep_cross_tenant (ADR 0021)';

-- Tenant ACTIVE chưa khởi tạo (provisioned_at null), tối đa p_batch, theo id. Chỉ trả id.
create function plt.list_tenants_to_provision(p_batch integer)
    returns setof uuid
    language sql
    stable
    security definer
    set search_path = pg_catalog, pg_temp
as $function$
    select t.id from plt.tenant t
    where t.status = 'ACTIVE' and t.provisioned_at is null
    order by t.id
    limit least(greatest(p_batch, 1), 1000)
$function$;

revoke all on function plt.list_tenants_to_provision(integer) from public;
grant execute on function plt.list_tenants_to_provision(integer) to mep_app;
comment on function plt.list_tenants_to_provision(integer) is 'Id của tối đa p_batch (kẹp 1..1000) tenant ACTIVE chưa khởi tạo xong; chỉ trả id; SECURITY DEFINER chủ mep_cross_tenant (ADR 0021)';

reset role;

-- Quyền nhạy cảm: không có quyền theo tenant nào cho việc này. Bên vận hành dùng mã operator.tenant:* khai ở
-- mep.security.service-clients; chúng KHÔNG nằm trong plt.permission nên không vai trò nào của tenant giữ được (ADR 0021).
