-- Khóa của máy chấm công và đường máy tự gửi lượt quẹt (GĐ 5 lát 3c, ADR 0062, thiết kế lát 3 mục 3.2, 3.3) — module hr, schema hr.
-- Gateway gọi lõi bằng token dịch vụ KHÔNG có tenant, nên lượt quẹt vào bảng qua hàm SECURITY DEFINER tự tra máy theo mã băm của khóa.

alter table hr.time_clock
    add column key_hash          char(64) check (key_hash ~ '^[0-9a-f]{64}$'),
    add column key_issued_at     timestamptz,
    add column last_received_at  timestamptz,
    add column rejected_punches  bigint not null default 0 check (rejected_punches >= 0),
    add column last_rejected_at  timestamptz,
    add constraint time_clock_key_ck check ((key_hash is null) = (key_issued_at is null));
-- Khóa phải chỉ đúng một máy trong mọi doanh nghiệp.
create unique index time_clock_key_uq on hr.time_clock (key_hash);
comment on column hr.time_clock.key_hash is 'SHA-256 của khóa máy; khóa chỉ hiện một lần lúc cấp. Trống là máy chưa tự gửi được';
comment on column hr.time_clock.last_received_at is 'Lần gần nhất máy gửi được, kể cả khi mọi lượt đều trùng; chỉ hr.accept_time_punches ghi';
comment on column hr.time_clock.rejected_punches is 'Tổng số lượt máy gửi mà không nhận, thường vì đồng hồ của máy sai; chỉ hr.accept_time_punches ghi';

-- Ba cột sau chỉ hàm bên dưới ghi.
revoke insert, update on hr.time_clock from mep_app;
grant insert (id, tenant_id, code, name, location, status, key_hash, key_issued_at, version, created_at, created_by, updated_at, updated_by)
    on hr.time_clock to mep_app;
grant update (name, location, status, key_hash, key_issued_at, version, updated_at, updated_by) on hr.time_clock to mep_app;

-- mep_cross_tenant bỏ qua RLS: chỉ cấp đúng thứ hàm bên dưới cần.
grant usage, create on schema hr to mep_cross_tenant;
grant select (id, tenant_id, status, key_hash, rejected_punches, last_rejected_at),
      update (last_received_at, rejected_punches, last_rejected_at) on hr.time_clock to mep_cross_tenant;
grant insert on hr.time_punch to mep_cross_tenant;

set role mep_cross_tenant;

-- Ghi các lượt của một máy vào doanh nghiệp của máy đó. Trả số lượt mới; null khi không máy đang dùng nào mang khóa này. Khóa dòng máy
-- để hai lần gửi cùng lúc của một máy xếp hàng. Từ chối khi app.tenant_id đã đặt: đường này chỉ của client dịch vụ.
create function hr.accept_time_punches(p_key_hash text, p_ids uuid[], p_cards text[], p_times timestamptz[], p_rejected integer,
                                       p_now timestamptz)
    returns integer
    language plpgsql
    security definer
    set search_path = pg_catalog, pg_temp
as $function$
declare
    v_clock    uuid;
    v_tenant   uuid;
    v_accepted integer;
begin
    if nullif(current_setting('app.tenant_id', true), '') is not null then
        raise exception 'Chỉ client dịch vụ (ngoài phạm vi tenant) được ghi lượt quẹt của máy' using errcode = '42501';
    end if;
    if cardinality(p_ids) > 1000 or cardinality(p_ids) <> cardinality(p_cards) or cardinality(p_ids) <> cardinality(p_times) then
        raise exception 'Danh sách lượt quẹt không hợp lệ' using errcode = '22023';
    end if;
    select c.id, c.tenant_id into v_clock, v_tenant
    from hr.time_clock c
    where c.key_hash = p_key_hash and c.status = 'ACTIVE'
    for no key update;
    if not found then
        return null;
    end if;
    insert into hr.time_punch (id, tenant_id, source, time_clock_id, card_no, punched_at, created_at)
    select p.id, v_tenant, 'DEVICE', v_clock, p.card_no, p.punched_at, p_now
    from unnest(p_ids, p_cards, p_times) as p (id, card_no, punched_at)
    on conflict do nothing;
    get diagnostics v_accepted = row_count;
    update hr.time_clock c
    set last_received_at = p_now,
        rejected_punches = c.rejected_punches + p_rejected,
        last_rejected_at = case when p_rejected > 0 then p_now else c.last_rejected_at end
    where c.id = v_clock;
    return v_accepted;
end
$function$;

revoke all on function hr.accept_time_punches(text, uuid[], text[], timestamptz[], integer, timestamptz) from public;
grant execute on function hr.accept_time_punches(text, uuid[], text[], timestamptz[], integer, timestamptz) to mep_app;
comment on function hr.accept_time_punches(text, uuid[], text[], timestamptz[], integer, timestamptz) is 'Ghi lượt quẹt máy chấm công tự gửi (ADR 0062): tự tra máy đang dùng và tenant theo mã băm của khóa, lượt đã có thì bỏ qua; trả số lượt mới, null khi khóa không đúng; từ chối khi app.tenant_id đã đặt';

reset role;
