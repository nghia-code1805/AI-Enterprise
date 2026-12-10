-- Hàng đợi yêu cầu tài khoản người dùng plt.account_request (ADR 0024) — module platform, schema plt.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md, docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.
--
-- Quản trị doanh nghiệp gửi yêu cầu tạo hoặc khóa tài khoản; đội vận hành (mep-ops, credential Keycloak chỉ ở đó) nhận, tạo
-- tài khoản ở Keycloak rồi báo xong; job account-provisioning của worker tạo hồ sơ plt.app_user. Bảng THEO TENANT (RLS đủ bộ):
-- tenant chỉ thấy yêu cầu của mình. Việc mep-ops đọc yêu cầu của mọi tenant và đổi trạng thái đứng ngoài phạm vi tenant, nên đi
-- qua hàm SECURITY DEFINER (ADR 0016); mep_app chỉ thêm yêu cầu mới và đánh dấu đã tạo hồ sơ, không tự đổi trạng thái.

create table plt.account_request (
    id            uuid         primary key,
    tenant_id     uuid         not null,
    request_type  text         not null,        -- CREATE_USER | DISABLE_USER
    username      varchar(100),                 -- tên đăng nhập sẽ tạo ở Keycloak (CREATE_USER)
    email         varchar(254),                 -- email của tài khoản sẽ tạo (CREATE_USER)
    display_name  varchar(200),                 -- tên hiển thị của hồ sơ sẽ tạo (CREATE_USER)
    user_id       uuid,                         -- id hồ sơ plt.app_user cần khóa tài khoản (DISABLE_USER); không khóa ngoại: yêu cầu là dấu vết, giữ nguyên dù hồ sơ bị thay đổi sau này
    status        text         not null,        -- PENDING | CLAIMED | DONE | REJECTED
    claimed_by    varchar(100),                 -- client dịch vụ của bên vận hành (azp) đã nhận yêu cầu
    claimed_at    timestamptz,
    keycloak_sub  uuid,                         -- sub của tài khoản Keycloak đã tạo (CREATE_USER xong): id của hồ sơ sẽ tạo
    completed_at  timestamptz,                  -- lúc DONE hoặc REJECTED
    reject_reason varchar(2000),
    provisioned_at timestamptz,                 -- lúc worker tạo xong hồ sơ (CREATE_USER đã DONE); null: chưa tạo
    version       bigint       not null,
    created_at    timestamptz  not null,
    created_by    uuid         not null,        -- người của doanh nghiệp đã gửi yêu cầu
    updated_at    timestamptz  not null,
    updated_by    uuid         not null,
    constraint account_request_type_ck check (request_type in ('CREATE_USER', 'DISABLE_USER')),
    constraint account_request_status_ck check (status in ('PENDING', 'CLAIMED', 'DONE', 'REJECTED')),
    constraint account_request_shape_ck check (
        (request_type = 'CREATE_USER' and username is not null and email is not null and display_name is not null and user_id is null)
        or (request_type = 'DISABLE_USER' and user_id is not null and username is null and email is null and display_name is null)),
    constraint account_request_username_ck check (username is null or username ~ '^[A-Za-z0-9._@-]{3,100}$'),
    constraint account_request_status_fields_ck check (
        (status = 'PENDING' and claimed_by is null and claimed_at is null and completed_at is null and keycloak_sub is null and reject_reason is null)
        or (status = 'CLAIMED' and claimed_by is not null and claimed_at is not null and completed_at is null and keycloak_sub is null and reject_reason is null)
        or (status = 'DONE' and claimed_by is not null and claimed_at is not null and completed_at is not null and reject_reason is null
            and (keycloak_sub is not null) = (request_type = 'CREATE_USER'))
        or (status = 'REJECTED' and completed_at is not null and reject_reason is not null and keycloak_sub is null)),
    constraint account_request_provisioned_ck check (
        provisioned_at is null or (request_type = 'CREATE_USER' and status = 'DONE'))
);

-- Một yêu cầu mở (chưa xong, chưa từ chối) cho mỗi tên đăng nhập và mỗi người dùng cần khóa: gửi trùng là lỗi, không xếp hàng hai lần.
create unique index account_request_open_username_uq
    on plt.account_request (tenant_id, lower(username))
    where request_type = 'CREATE_USER' and status in ('PENDING', 'CLAIMED');
create unique index account_request_open_user_uq
    on plt.account_request (tenant_id, user_id)
    where request_type = 'DISABLE_USER' and status in ('PENDING', 'CLAIMED');
-- Màn hình của tenant: yêu cầu mới nhất trước.
create index account_request_tenant_idx on plt.account_request (tenant_id, created_at desc, id);
-- Hàng đợi của mep-ops (mọi tenant): chỉ yêu cầu còn mở, theo thứ tự gửi.
create index account_request_open_idx on plt.account_request (created_at, id) where status in ('PENDING', 'CLAIMED');
-- Job account-provisioning: tài khoản đã tạo xong ở Keycloak mà hồ sơ chưa có.
create index account_request_to_provision_idx on plt.account_request (created_at, id)
    where request_type = 'CREATE_USER' and status = 'DONE' and provisioned_at is null;

comment on table plt.account_request is 'Hàng đợi yêu cầu tạo hoặc khóa tài khoản người dùng của tenant; đội vận hành (mep-ops) xử lý và tạo tài khoản ở Keycloak, worker tạo hồ sơ plt.app_user; mỗi tenant chỉ thấy yêu cầu của mình (RLS); đổi trạng thái chỉ qua hàm SECURITY DEFINER (ADR 0024)';
comment on column plt.account_request.request_type is 'CREATE_USER: tạo tài khoản mới (username, email, display_name); DISABLE_USER: khóa tài khoản của hồ sơ user_id (hồ sơ đã được đặt DISABLED ngay lúc gửi)';
comment on column plt.account_request.status is 'PENDING: chờ nhận; CLAIMED: một mep-ops đã nhận; DONE: đã tạo hoặc khóa xong ở Keycloak; REJECTED: bị từ chối kèm lý do. Chỉ đi tiến, không lùi (MEP05)';
comment on column plt.account_request.claimed_by is 'Client dịch vụ (azp của token) của bên vận hành đã nhận yêu cầu, không phải người dùng của tenant';
comment on column plt.account_request.keycloak_sub is 'sub của tài khoản Keycloak đã tạo; thành id của hồ sơ plt.app_user (ADR 0020)';
comment on column plt.account_request.provisioned_at is 'Lúc job account-provisioning tạo xong hồ sơ; null: chưa tạo (chỉ CREATE_USER đã DONE)';

alter table plt.account_request enable row level security;
alter table plt.account_request force row level security;
create policy account_request_tenant_isolation on plt.account_request
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Dòng mới luôn ở PENDING (mep_app có insert trên mọi cột nên không để nó tự chèn dòng CLAIMED hay DONE); sau đó chỉ đi tiến
-- PENDING -> CLAIMED -> DONE | REJECTED (PENDING cũng được REJECTED thẳng), dòng đã DONE hoặc REJECTED không đổi trạng thái nữa.
create function plt.guard_account_request_status() returns trigger
language plpgsql
as $$
declare
    v_old integer;
    v_new integer;
begin
    if tg_op = 'INSERT' then
        if new.status <> 'PENDING' then
            raise exception using
                errcode = 'MEP05',
                message = format('Yêu cầu tài khoản mới phải ở PENDING, không phải %s', new.status);
        end if;
        return new;
    end if;
    v_old := case old.status when 'PENDING' then 0 when 'CLAIMED' then 1 else 2 end;
    v_new := case new.status when 'PENDING' then 0 when 'CLAIMED' then 1 else 2 end;
    if v_new < v_old or (v_old = 2 and new.status is distinct from old.status) then
        raise exception using
            errcode = 'MEP05',
            message = format('Yêu cầu tài khoản id=%s không lùi trạng thái: %s -> %s', old.id, old.status, new.status);
    end if;
    return new;
end;
$$;

comment on function plt.guard_account_request_status() is
    'Trigger before insert or update for each row của plt.account_request: dòng mới phải ở PENDING; sau đó trạng thái chỉ đi tiến PENDING -> CLAIMED -> DONE | REJECTED, dòng đã DONE hoặc REJECTED không đổi trạng thái; báo lỗi MEP05 (ADR 0024)';

create trigger account_request_guard_status
    before insert or update on plt.account_request
    for each row execute function plt.guard_account_request_status();

-- Không xóa yêu cầu (là dấu vết ai xin tài khoản nào). Ứng dụng thêm yêu cầu mới và chỉ đánh dấu đã tạo hồ sơ
-- (job account-provisioning cập nhật qua JPA: provisioned_at, version và dấu vết sửa); trạng thái đổi bằng hàm bên dưới.
revoke update, delete, truncate on plt.account_request from mep_app;
grant select, insert on plt.account_request to mep_app;
grant update (provisioned_at, version, updated_at, updated_by) on plt.account_request to mep_app;

-- mep_cross_tenant bỏ qua RLS: chỉ cấp đúng thứ các hàm bên dưới cần (hàm báo xong đọc id và tenant của hồ sơ để không nhận một
-- tài khoản đã là hồ sơ của tenant khác).
grant select, update on plt.account_request to mep_cross_tenant;
grant select (id, tenant_id) on plt.app_user to mep_cross_tenant;

-- Hàm tạo trong khối set role ... reset role để chủ là mep_cross_tenant (ADR 0016). Mọi hàm đọc và ghi hàng đợi từ chối khi
-- app.tenant_id đã đặt (request của client vận hành không có tenant): lớp thứ hai sau @PreAuthorize và Operators.requireOperator();
-- không chống được code đã bị chiếm tự bỏ biến phiên, giới hạn đã biết của ADR 0024 và 0021.
set role mep_cross_tenant;

-- Yêu cầu còn mở (PENDING hoặc CLAIMED) của mọi tenant, theo thứ tự gửi, tối đa p_batch (kẹp 1..100). Ngoại lệ có chủ ý của "chỉ trả
-- id" (ADR 0024): mep-ops cần tên đăng nhập, email và tên hiển thị để tạo tài khoản; p_status null: cả hai trạng thái.
create function plt.list_open_account_requests(p_status text, p_batch integer)
    returns table (id uuid, tenant_id uuid, request_type text, username text, email text, display_name text,
                   user_id uuid, status text, created_at timestamptz)
    language plpgsql
    stable
    security definer
    set search_path = pg_catalog, pg_temp
as $function$
begin
    if nullif(current_setting('app.tenant_id', true), '') is not null then
        raise exception 'Chỉ bên vận hành (ngoài phạm vi tenant) được đọc hàng đợi yêu cầu tài khoản' using errcode = '42501';
    end if;
    return query
        select r.id, r.tenant_id, r.request_type, r.username::text, r.email::text, r.display_name::text,
               r.user_id, r.status, r.created_at
        from plt.account_request r
        where r.status in ('PENDING', 'CLAIMED') and (p_status is null or r.status = p_status)
        order by r.created_at, r.id
        limit least(greatest(p_batch, 1), 100);
end
$function$;

revoke all on function plt.list_open_account_requests(text, integer) from public;
grant execute on function plt.list_open_account_requests(text, integer) to mep_app;
comment on function plt.list_open_account_requests(text, integer) is 'Yêu cầu tài khoản còn mở (PENDING | CLAIMED) của mọi tenant theo thứ tự gửi, tối đa p_batch (kẹp 1..100), kèm tên đăng nhập, email và tên hiển thị mep-ops cần; từ chối trong phạm vi tenant; SECURITY DEFINER chủ mep_cross_tenant (ADR 0024)';

-- Nhận yêu cầu: PENDING -> CLAIMED. Trả 1 nếu nhận được, 0 nếu yêu cầu không còn PENDING (đã có người nhận hoặc đã xong);
-- không có yêu cầu: P0002. Khóa dòng để hai mep-ops nhận đồng thời thì chỉ một bên thắng.
create function plt.claim_account_request(p_id uuid, p_actor text, p_now timestamptz, p_by uuid)
    returns integer
    language plpgsql
    security definer
    set search_path = pg_catalog, pg_temp
as $function$
declare
    v_status text;
begin
    if nullif(current_setting('app.tenant_id', true), '') is not null then
        raise exception 'Chỉ bên vận hành (ngoài phạm vi tenant) được nhận yêu cầu tài khoản' using errcode = '42501';
    end if;
    select r.status into v_status from plt.account_request r where r.id = p_id for update;
    if not found then
        raise exception 'Không có yêu cầu tài khoản' using errcode = 'P0002';
    end if;
    if v_status <> 'PENDING' then
        return 0;
    end if;
    update plt.account_request
       set status = 'CLAIMED', claimed_by = p_actor, claimed_at = p_now, version = version + 1, updated_at = p_now, updated_by = p_by
     where id = p_id;
    return 1;
end
$function$;

revoke all on function plt.claim_account_request(uuid, text, timestamptz, uuid) from public;
grant execute on function plt.claim_account_request(uuid, text, timestamptz, uuid) to mep_app;
comment on function plt.claim_account_request(uuid, text, timestamptz, uuid) is 'Nhận yêu cầu tài khoản PENDING -> CLAIMED; trả 1 đã nhận, 0 khi không còn PENDING, P0002 khi không có yêu cầu; từ chối trong phạm vi tenant; SECURITY DEFINER chủ mep_cross_tenant (ADR 0024)';

-- Báo xong: CLAIMED -> DONE, chỉ bên đã nhận mới báo được. CREATE_USER phải kèm p_keycloak_sub, DISABLE_USER thì không (ràng buộc
-- của bảng). Trả 1 nếu xong, 0 nếu yêu cầu không ở CLAIMED hoặc do bên khác nhận; không có yêu cầu: P0002.
create function plt.complete_account_request(p_id uuid, p_actor text, p_keycloak_sub uuid, p_now timestamptz, p_by uuid)
    returns integer
    language plpgsql
    security definer
    set search_path = pg_catalog, pg_temp
as $function$
declare
    v_status text;
    v_claimed_by text;
    v_tenant uuid;
begin
    if nullif(current_setting('app.tenant_id', true), '') is not null then
        raise exception 'Chỉ bên vận hành (ngoài phạm vi tenant) được báo xong yêu cầu tài khoản' using errcode = '42501';
    end if;
    select r.status, r.claimed_by, r.tenant_id into v_status, v_claimed_by, v_tenant
      from plt.account_request r where r.id = p_id for update;
    if not found then
        raise exception 'Không có yêu cầu tài khoản' using errcode = 'P0002';
    end if;
    if v_status <> 'CLAIMED' or v_claimed_by is distinct from p_actor then
        return 0;
    end if;
    -- id hồ sơ là khóa chính toàn bảng: tài khoản đã là hồ sơ của tenant khác thì job tạo hồ sơ sẽ lỗi mãi; báo ngay lúc này.
    if p_keycloak_sub is not null
       and exists (select 1 from plt.app_user u where u.id = p_keycloak_sub and u.tenant_id <> v_tenant) then
        raise exception 'Tài khoản đã thuộc doanh nghiệp khác' using errcode = '23505';
    end if;
    update plt.account_request
       set status = 'DONE', keycloak_sub = p_keycloak_sub, completed_at = p_now, version = version + 1, updated_at = p_now, updated_by = p_by
     where id = p_id;
    return 1;
end
$function$;

revoke all on function plt.complete_account_request(uuid, text, uuid, timestamptz, uuid) from public;
grant execute on function plt.complete_account_request(uuid, text, uuid, timestamptz, uuid) to mep_app;
comment on function plt.complete_account_request(uuid, text, uuid, timestamptz, uuid) is 'Báo xong yêu cầu tài khoản CLAIMED -> DONE (chỉ bên đã nhận; CREATE_USER kèm keycloak_sub); trả 1 đã xong, 0 khi sai trạng thái hoặc bên khác nhận, P0002 khi không có yêu cầu; từ chối trong phạm vi tenant; SECURITY DEFINER chủ mep_cross_tenant (ADR 0024)';

-- Từ chối: PENDING hoặc CLAIMED -> REJECTED kèm lý do; yêu cầu đã nhận chỉ bên đã nhận từ chối được. Trả 1 / 0 như trên.
create function plt.reject_account_request(p_id uuid, p_actor text, p_reason text, p_now timestamptz, p_by uuid)
    returns integer
    language plpgsql
    security definer
    set search_path = pg_catalog, pg_temp
as $function$
declare
    v_status text;
    v_claimed_by text;
begin
    if nullif(current_setting('app.tenant_id', true), '') is not null then
        raise exception 'Chỉ bên vận hành (ngoài phạm vi tenant) được từ chối yêu cầu tài khoản' using errcode = '42501';
    end if;
    select r.status, r.claimed_by into v_status, v_claimed_by from plt.account_request r where r.id = p_id for update;
    if not found then
        raise exception 'Không có yêu cầu tài khoản' using errcode = 'P0002';
    end if;
    if v_status not in ('PENDING', 'CLAIMED') or (v_status = 'CLAIMED' and v_claimed_by is distinct from p_actor) then
        return 0;
    end if;
    update plt.account_request
       set status = 'REJECTED', reject_reason = p_reason, completed_at = p_now, version = version + 1, updated_at = p_now, updated_by = p_by
     where id = p_id;
    return 1;
end
$function$;

revoke all on function plt.reject_account_request(uuid, text, text, timestamptz, uuid) from public;
grant execute on function plt.reject_account_request(uuid, text, text, timestamptz, uuid) to mep_app;
comment on function plt.reject_account_request(uuid, text, text, timestamptz, uuid) is 'Từ chối yêu cầu tài khoản PENDING | CLAIMED -> REJECTED kèm lý do (yêu cầu đã nhận chỉ bên đã nhận từ chối được); trả 1 đã từ chối, 0 khi sai trạng thái hoặc bên khác nhận, P0002 khi không có yêu cầu; từ chối trong phạm vi tenant; SECURITY DEFINER chủ mep_cross_tenant (ADR 0024)';

-- Yêu cầu CREATE_USER đã DONE mà hồ sơ chưa tạo, của mọi tenant, theo thứ tự gửi, tối đa p_batch (kẹp 1..1000). Chỉ trả id và tenant.
create function plt.list_account_requests_to_provision(p_batch integer)
    returns table (id uuid, tenant_id uuid)
    language sql
    stable
    security definer
    set search_path = pg_catalog, pg_temp
as $function$
    select r.id, r.tenant_id from plt.account_request r
    where r.request_type = 'CREATE_USER' and r.status = 'DONE' and r.provisioned_at is null
    order by r.created_at, r.id
    limit least(greatest(p_batch, 1), 1000)
$function$;

revoke all on function plt.list_account_requests_to_provision(integer) from public;
grant execute on function plt.list_account_requests_to_provision(integer) to mep_app;
comment on function plt.list_account_requests_to_provision(integer) is 'Id và tenant của tối đa p_batch (kẹp 1..1000) yêu cầu CREATE_USER đã DONE mà hồ sơ chưa tạo, theo thứ tự gửi; chỉ trả id và tenant; SECURITY DEFINER chủ mep_cross_tenant (ADR 0024)';

reset role;

-- Quyền nghiệp vụ của tenant. Hai quyền đều nhạy cảm (tạo tài khoản là việc dễ bị lạm dụng nhất; sẽ đòi đăng nhập hai lớp, ADR 0023).
-- Bên vận hành dùng mã operator.account-request:read|process khai ở mep.security.service-clients: chúng KHÔNG nằm trong plt.permission
-- nên không vai trò nào của tenant giữ được (như operator.tenant:*, ADR 0021).
insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'platform.account-request:read',   'platform', 'account-request', 'read',   true, 'Xem các yêu cầu tạo hoặc khóa tài khoản người dùng của doanh nghiệp mình'),
    (gen_random_uuid(), 'platform.account-request:create', 'platform', 'account-request', 'create', true, 'Gửi yêu cầu tạo hoặc khóa tài khoản người dùng (từng người hoặc nhập CSV) cho đội vận hành xử lý');
