-- Quản đốc sửa, bổ sung, loại dòng việc ở trạm và gom thành phiếu báo công đoạn (GĐ 5 lát 7b, ADR 0066, thiết kế lát 7 mục 7).

alter table mfg.station_entry
    alter column station_id drop not null,                      -- trống là dòng quản đốc bổ sung
    add column worker_started_at        timestamptz,            -- bốn cột worker_*: số công nhân đã bấm, chép lại ở lần quản đốc sửa đầu tiên
    add column worker_finished_at       timestamptz,
    add column worker_good_quantity     numeric(19,4),
    add column worker_rejected_quantity numeric(19,4),
    add column change_reason            varchar(500),           -- lý do của lần sửa, bổ sung hoặc loại sau cùng
    add column editors                  uuid[] not null default '{}', -- người đã sửa, bổ sung, loại, người sau cùng đứng cuối; mặc định cho bản core-api cũ còn chạy lúc triển khai cuốn chiếu
    add column voided_at                timestamptz,            -- đã loại: không vào phiếu báo
    add column operation_report_id      uuid;                   -- phiếu báo của lần gom gần nhất

alter table mfg.station_entry
    add constraint station_entry_changed_ck check ((change_reason is null) = (cardinality(editors) = 0)),
    add constraint station_entry_worker_ck check ((worker_started_at is null) = (worker_good_quantity is null)
        and (worker_started_at is null) = (worker_rejected_quantity is null)
        and (worker_started_at is not null or worker_finished_at is null)
        and (worker_started_at is null or change_reason is not null)),
    add constraint station_entry_added_ck check (station_id is not null
        or (change_reason is not null and worker_started_at is null and finished_at is not null)),
    add constraint station_entry_voided_ck check (voided_at is null or change_reason is not null);

-- operation_report_id không có khóa ngoại: dòng việc không phải dòng của phiếu báo (SchemaLintIT, DOCUMENT_LINE_WITHOUT_GUARD_TRIGGER), phiếu đã
-- ghi sổ mà bị đảo thì phải gỡ được. Xóa phiếu nháp thì StationEntryLinks gỡ trong cùng transaction.
create index station_entry_report_idx on mfg.station_entry (tenant_id, operation_report_id);

-- Loại một việc đang mở thì người đó bắt đầu được việc khác.
drop index mfg.station_entry_working_uq;
create unique index station_entry_working_uq on mfg.station_entry (tenant_id, employee_id)
    where finished_at is null and voided_at is null;

-- Xóa theo hạn: mep_app không có quyền xóa mfg.station_entry; hàm chỉ xóa trong tenant của transaction và tự từ chối mốc mới hơn 24 tháng.
grant usage, create on schema mfg to mep_cross_tenant;
grant select, delete on mfg.station_entry to mep_cross_tenant;
grant select on mfg.operation_report to mep_cross_tenant;

set role mep_cross_tenant;

create function mfg.purge_station_entries(p_before date, p_batch integer)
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
        raise exception 'Xóa dòng việc ở trạm phải chạy trong phạm vi một tenant' using errcode = '42501';
    end if;
    if p_before is null or p_before > ((now() at time zone 'Asia/Ho_Chi_Minh') - interval '24 months')::date then
        raise exception 'Chỉ xóa được dòng việc đã quá 24 tháng' using errcode = '22023';
    end if;
    if p_batch is null or p_batch not between 1 and 10000 then
        raise exception 'Cỡ lô phải trong khoảng 1..10000' using errcode = '22023';
    end if;
    -- Dòng chưa vào phiếu đã ghi sổ thì giữ: công nhân còn phải được trả tiền.
    delete from mfg.station_entry t
    where t.id in (
        select e.id from mfg.station_entry e
            left join mfg.operation_report r on r.id = e.operation_report_id and r.tenant_id = v_tenant
        where e.tenant_id = v_tenant and e.work_date < p_before and (e.voided_at is not null or r.status = 'POSTED')
        order by e.work_date
        limit p_batch);
    get diagnostics v_deleted = row_count;
    return v_deleted;
end
$function$;

revoke all on function mfg.purge_station_entries(date, integer) from public;
grant execute on function mfg.purge_station_entries(date, integer) to mep_app;
comment on function mfg.purge_station_entries(date, integer) is 'Xóa một lô dòng việc ở trạm trước p_before đã vào phiếu báo ghi sổ hoặc đã loại, của tenant hiện tại (ADR 0066); từ chối mốc mới hơn 24 tháng; trả số dòng đã xóa';

reset role;
