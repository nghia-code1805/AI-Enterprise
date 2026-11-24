-- Dọn sự kiện outbox đã DONE quá hạn lưu (ADR 0017, ADR 0016). Mẫu hàm SECURITY DEFINER đa tenant:
-- docs/db/quy-uoc.md, mục "Hàm SECURITY DEFINER đa tenant". Luôn ghi rõ schema; không dựa vào search_path.

-- mep_cross_tenant bỏ qua RLS nên thấy sự kiện của mọi tenant; V202611241200 đã cấp select, ở đây thêm đúng quyền xóa.
-- Dòng plt.outbox_handled của sự kiện bị xóa đi theo khóa ngoại (on delete cascade): hành động khóa ngoại do PostgreSQL chạy
-- dưới quyền chủ của bảng con (mep_owner) và không áp RLS, nên mep_cross_tenant không cần quyền gì trên plt.outbox_handled.
grant delete on plt.outbox_event to mep_cross_tenant;

-- Tạo bằng chính mep_cross_tenant (set role) để nó là chủ hàm ngay từ đầu (xem V202611241000).
set role mep_cross_tenant;

-- Xóa tối đa p_batch (kẹp 1..10000) sự kiện DONE có processed_at < p_before của MỌI tenant, trả số sự kiện đã xóa. Không bao giờ
-- đụng tới sự kiện PENDING hay FAILED: FAILED chờ người xử lý, PENDING chưa xong. Theo thứ tự processed_at để dùng
-- outbox_event_done_idx (index một phần của sự kiện DONE) thay vì quét cả bảng. Thời điểm do người gọi truyền (bean Clock),
-- không dùng now(). Điều kiện status/processed_at nhắc lại ở delete ngoài cho chắc dù DONE không bao giờ bị sửa lại.
-- Chỉ trả số đếm, không trả dữ liệu của sự kiện nào.
create function plt.purge_outbox_events(p_before timestamptz, p_batch integer)
    returns integer
    language sql
    security definer
    set search_path = pg_catalog, pg_temp
as $function$
    with old_events as (
        select e.id
        from plt.outbox_event e
        where e.status = 'DONE'
          and e.processed_at < p_before
        order by e.processed_at
        limit least(greatest(p_batch, 1), 10000)
    ),
    deleted as (
        delete from plt.outbox_event e
        using old_events o
        where e.id = o.id
          and e.status = 'DONE'
          and e.processed_at < p_before
        returning e.id
    )
    select count(*)::integer from deleted
$function$;

revoke all on function plt.purge_outbox_events(timestamptz, integer) from public;
grant execute on function plt.purge_outbox_events(timestamptz, integer) to mep_app;

comment on function plt.purge_outbox_events(timestamptz, integer) is 'Xóa tối đa p_batch (kẹp 1..10000) sự kiện outbox DONE có processed_at < p_before của mọi tenant (plt.outbox_handled xóa theo khóa ngoại cascade), trả số đã xóa; không bao giờ xóa PENDING/FAILED; SECURITY DEFINER chủ mep_cross_tenant (bỏ qua RLS), chỉ mep_app được gọi (ADR 0016, ADR 0017)';

reset role;
