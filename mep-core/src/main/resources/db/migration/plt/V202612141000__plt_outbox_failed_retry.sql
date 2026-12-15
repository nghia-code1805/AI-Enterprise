-- Công cụ của đội vận hành cho sự kiện outbox FAILED (ADR 0033, mục 4) — module platform, schema plt.
-- Quy ước: docs/db/quy-uoc.md, mục Hàm SECURITY DEFINER đa tenant. Luôn ghi rõ schema.
--
-- Sự kiện FAILED (hết mep.outbox.max-attempts lần thử) chờ người xử lý. Bên vận hành liệt kê sự kiện FAILED của mọi tenant và đưa
-- một sự kiện về PENDING (attempts = 0, đến hạn ngay) sau khi đã sửa nguyên nhân. Handler đã xử lý xong sự kiện đó
-- (plt.outbox_handled) không chạy lại. Hai hàm nhìn ngang tenant nên là SECURITY DEFINER của mep_cross_tenant; chỉ trả id,
-- tenant, loại, số lần thử và thời điểm: không trả nội dung sự kiện hay lỗi gốc (có thể mang dữ liệu của tenant).

-- Hàm đặt lại phải sửa được trạng thái: mep_cross_tenant đã có select (V202611241200), thêm update đúng các cột cần.
grant update (status, attempts, available_at, last_error, version, updated_at, updated_by) on plt.outbox_event to mep_cross_tenant;

set role mep_cross_tenant;

-- Liệt kê tối đa p_limit (kẹp 1..500) sự kiện FAILED của mọi tenant, mới nhất trước.
create function plt.list_failed_outbox_events(p_limit integer)
    returns table (event_id uuid, tenant_id uuid, event_type varchar, attempts integer, created_at timestamptz,
                   updated_at timestamptz)
    language sql
    security definer
    set search_path = pg_catalog, pg_temp
as $function$
    select e.id, e.tenant_id, e.event_type, e.attempts, e.created_at, e.updated_at
    from plt.outbox_event e
    where e.status = 'FAILED'
    order by e.updated_at desc, e.id
    limit least(greatest(p_limit, 1), 500)
$function$;

revoke all on function plt.list_failed_outbox_events(integer) from public;
grant execute on function plt.list_failed_outbox_events(integer) to mep_app;

comment on function plt.list_failed_outbox_events(integer) is 'Liệt kê (id, tenant, loại, số lần thử, lúc tạo, lúc FAILED) tối đa p_limit (kẹp 1..500) sự kiện outbox FAILED của mọi tenant, mới nhất trước; không trả nội dung hay lỗi; SECURITY DEFINER chủ mep_cross_tenant, chỉ mep_app được gọi (ADR 0016, ADR 0033)';

-- Đưa một sự kiện FAILED về PENDING, đến hạn ở p_now, attempts = 0, xóa last_error. Trả true nếu đã đặt lại; false nếu không có
-- sự kiện đó hoặc nó không còn FAILED (DONE và PENDING không bị đụng). Thời điểm và người làm do người gọi truyền (Clock, client
-- dịch vụ), không dùng now().
create function plt.retry_failed_outbox_event(p_event_id uuid, p_now timestamptz, p_actor uuid)
    returns boolean
    language sql
    security definer
    set search_path = pg_catalog, pg_temp
as $function$
    with changed as (
        update plt.outbox_event
        set status = 'PENDING', attempts = 0, available_at = p_now, last_error = null,
            version = version + 1, updated_at = p_now, updated_by = p_actor
        where id = p_event_id and status = 'FAILED'
        returning 1
    )
    select exists (select 1 from changed)
$function$;

revoke all on function plt.retry_failed_outbox_event(uuid, timestamptz, uuid) from public;
grant execute on function plt.retry_failed_outbox_event(uuid, timestamptz, uuid) to mep_app;

comment on function plt.retry_failed_outbox_event(uuid, timestamptz, uuid) is 'Đưa sự kiện outbox FAILED về PENDING (attempts 0, đến hạn ở p_now); true nếu đã đặt lại, false nếu không có hoặc không còn FAILED; SECURITY DEFINER chủ mep_cross_tenant, chỉ mep_app được gọi (ADR 0016, ADR 0033)';

reset role;
