-- Hàm SECURITY DEFINER đa tenant đầu tiên của MEP: dọn bản ghi quá hạn của plt.idempotency_record (ADR 0016).
-- Quy ước, docs/db/quy-uoc.md mục "Hàm SECURITY DEFINER đa tenant". Luôn ghi rõ schema; không dựa vào search_path.

-- Role mep_cross_tenant do infra/db/init/03-cross-tenant.sql tạo (chạy lúc khởi tạo volume). Volume dev cũ chưa có nó:
-- báo lỗi dễ hiểu ở đây thay vì "role does not exist" trơ trụi ở câu lệnh sau.
do $$
begin
    if not exists (select from pg_roles where rolname = 'mep_cross_tenant') then
        raise exception 'Thiếu role mep_cross_tenant: chạy infra/db/init/03-cross-tenant.sql — xem CLAUDE.md, mục Lệnh'
            using errcode = 'undefined_object';
    end if;
end
$$;

-- Chỉ mep_owner được SET ROLE sang mep_cross_tenant (03-cross-tenant.sql). Role này cần schema plt để tạo và thay hàm.
grant usage, create on schema plt to mep_cross_tenant;

-- Dọn theo hạn: tìm các dòng quá hạn mà không quét cả bảng.
create index idempotency_record_expires_idx on plt.idempotency_record (expires_at);

-- mep_cross_tenant bỏ qua RLS nên thấy mọi tenant; chỉ cần đọc và xóa đúng bảng này.
grant select, delete on plt.idempotency_record to mep_cross_tenant;

-- Hàm tạo bằng chính mep_cross_tenant (set role) để nó là chủ ngay từ đầu: chủ hàm quyết định quyền khi chạy. mep_owner chỉ có
-- SET chứ không thừa hưởng, nên mọi câu lệnh liên quan tới hàm (create, revoke, grant, và create or replace ở migration sau)
-- nằm trong khối set role ... reset role.
set role mep_cross_tenant;

-- Xóa tối đa p_batch bản ghi quá hạn của MỌI tenant (p_batch kẹp vào khoảng 1..10000), trả số bản ghi đã xóa.
-- Điều kiện quá hạn giống IdempotencyFilter (bản ghi bị coi là chưa có khi !expiresAt.isAfter(now)): expires_at <= p_now.
-- Thời điểm do người gọi truyền (bean Clock), không dùng now() để test đặt được mốc.
-- Không dùng "for update skip locked" ở truy vấn con vì khóa dòng đòi quyền update, mà mep_cross_tenant chỉ có select và delete (quyền tối thiểu
-- cho role bỏ qua RLS). delete tự khóa các dòng nó xóa: gặp dòng đang bị request cùng khóa giữ (filter xóa bản quá hạn rồi ghi lại) thì chờ
-- request đó xong rồi bỏ qua dòng đã mất, nên lần dọn này có thể xóa ít hơn p_batch và lần sau lấy phần còn lại.
-- Điều kiện r.expires_at <= p_now nhắc lại ở delete ngoài: sau khi chờ khóa dòng, PostgreSQL kiểm lại điều kiện của câu lệnh
-- ngoài trên phiên bản dòng mới nhất, nên dòng được gia hạn trong lúc dọn chờ khóa không bị xóa nhầm.
-- Chỉ trả số đếm, không trả dữ liệu của bản ghi nào.
create function plt.purge_idempotency_records(p_now timestamptz, p_batch integer)
    returns integer
    language sql
    security definer
    set search_path = pg_catalog, pg_temp
as $function$
    with expired as (
        select r.id
        from plt.idempotency_record r
        where r.expires_at <= p_now
        order by r.expires_at
        limit least(greatest(p_batch, 1), 10000)
    ),
    deleted as (
        delete from plt.idempotency_record r
        using expired e
        where r.id = e.id
          and r.expires_at <= p_now
        returning r.id
    )
    select count(*)::integer from deleted
$function$;

-- Thu quyền mặc định của PUBLIC rồi cấp riêng cho ứng dụng; mep_readonly và role khác không gọi được.
revoke all on function plt.purge_idempotency_records(timestamptz, integer) from public;
grant execute on function plt.purge_idempotency_records(timestamptz, integer) to mep_app;

comment on function plt.purge_idempotency_records(timestamptz, integer) is 'Xóa tối đa p_batch (kẹp 1..10000) bản ghi plt.idempotency_record có expires_at <= p_now của mọi tenant, trả số đã xóa; SECURITY DEFINER chủ mep_cross_tenant (bỏ qua RLS), chỉ mep_app được gọi (ADR 0016)';

reset role;

comment on table plt.idempotency_record is 'Phản hồi 2xx đã lưu theo khóa chống gửi trùng (Idempotency-Key) của POST /api, giữ theo expires_at (mặc định 24 giờ) để phát lại khi client gửi lại cùng khóa; bản ghi quá hạn được coi như chưa có và do hàm plt.purge_idempotency_records dọn (ADR 0014, ADR 0016)';
comment on column plt.idempotency_record.expires_at is 'Hết hạn giữ khóa; quá thời điểm này (expires_at <= giờ hiện tại) bản ghi được coi như chưa có và hàm plt.purge_idempotency_records xóa nó';
