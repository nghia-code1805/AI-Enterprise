-- Xóa lượt quẹt quá 24 tháng (GĐ 5 lát 4, ADR 0062 mục 10, ADR 0064) — module hr, schema hr.
-- mep_app không có quyền xóa hr.time_punch; hàm chỉ xóa trong tenant của transaction và tự từ chối mốc mới hơn 24 tháng.

grant select, delete on hr.time_punch to mep_cross_tenant;

set role mep_cross_tenant;

create function hr.purge_time_punches(p_before timestamptz, p_batch integer)
    returns integer
    language plpgsql
    security definer
    set search_path = pg_catalog, pg_temp
as $function$
declare
    v_tenant  uuid := nullif(current_setting('app.tenant_id', true), '')::uuid;
    v_deleted integer;
begin
    if v_tenant is null then
        raise exception 'Xóa lượt quẹt phải chạy trong phạm vi một tenant' using errcode = '42501';
    end if;
    -- Tính theo lịch Việt Nam như bên gọi: theo UTC thì đêm 01/3 sau năm nhuận lệch một ngày.
    if p_before is null
        or p_before > ((now() at time zone 'Asia/Ho_Chi_Minh') - interval '24 months') at time zone 'Asia/Ho_Chi_Minh' then
        raise exception 'Chỉ xóa được lượt quẹt đã quá 24 tháng' using errcode = '22023';
    end if;
    if p_batch is null or p_batch not between 1 and 10000 then
        raise exception 'Cỡ lô phải trong khoảng 1..10000' using errcode = '22023';
    end if;
    delete from hr.time_punch t
    where t.id in (
        select p.id from hr.time_punch p
        where p.tenant_id = v_tenant and p.punched_at < p_before
        order by p.punched_at
        limit p_batch);
    get diagnostics v_deleted = row_count;
    return v_deleted;
end
$function$;

revoke all on function hr.purge_time_punches(timestamptz, integer) from public;
grant execute on function hr.purge_time_punches(timestamptz, integer) to mep_app;
comment on function hr.purge_time_punches(timestamptz, integer) is 'Xóa một lô lượt quẹt trước p_before của tenant hiện tại (ADR 0062); từ chối mốc mới hơn 24 tháng; trả số dòng đã xóa';

reset role;
