-- Outbox: hàng đợi sự kiện nằm trong PostgreSQL (ADR 0002, ADR 0017) — module platform, schema plt.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md, docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.
--
-- Một sự kiện là một dòng plt.outbox_event, ghi cùng transaction với chứng từ (PlatformApi.publish). Worker xử lý theo từng
-- cặp (sự kiện, handler), mỗi cặp một transaction, và ghi nhận cặp đã xong vào plt.outbox_handled để một handler không chạy
-- hai lần cho cùng một sự kiện dù handler khác của sự kiện đó lỗi rồi thử lại.

create table plt.outbox_event (
    id             uuid         primary key,                 -- UUID v7 do ứng dụng sinh, không default (ADR 0010)
    tenant_id      uuid         not null,
    event_type     varchar(100) not null,                    -- <module>.<Tên>, ví dụ tst.SampleVoucherApproved
    aggregate_type varchar(100) not null,                    -- <module>.<bảng>, ví dụ tst.sample_voucher
    aggregate_id   uuid         not null,                    -- id của chứng từ/đối tượng phát sinh sự kiện (bảng của module nguồn, không khóa ngoại)
    payload        jsonb        not null,                    -- nội dung sự kiện (PlatformJson), tối đa 65536 byte
    status         text         not null check (status in ('PENDING', 'DONE', 'FAILED')),
    attempts       integer      not null check (attempts >= 0),
    available_at   timestamptz  not null,                    -- chỉ xử lý khi available_at <= giờ hiện tại; thử lại thì dời về sau
    last_error     text,                                     -- tên lớp và thông điệp lỗi của lần thử gần nhất
    trace_id       varchar(32),                              -- traceId của request đã phát sinh sự kiện, để lần theo log
    processed_at   timestamptz,                              -- lúc chuyển DONE
    version        bigint       not null,                    -- khóa lạc quan
    created_at     timestamptz  not null,                    -- ứng dụng đặt theo Clock, không default now()
    created_by     uuid         not null,
    updated_at     timestamptz  not null,
    updated_by     uuid         not null,
    -- Đích của khóa ngoại ghép từ plt.outbox_handled: khóa ngoại một cột để dòng của tenant này trỏ vào dòng của tenant khác
    -- (PostgreSQL kiểm khóa ngoại bỏ qua RLS), nên luôn ghép (tenant_id, id) — docs/db/quy-uoc.md, mục Mẫu đầu – dòng.
    constraint outbox_event_tenant_id_uq unique (tenant_id, id)
);

-- Poller lấy theo thứ tự đến hạn: chỉ các dòng còn chờ nằm trong index nên nó nhỏ dù bảng giữ cả sự kiện DONE.
create index outbox_event_pending_idx on plt.outbox_event (available_at, id) where status = 'PENDING';

-- Job dọn sự kiện DONE đã quá hạn lưu (task sau) duyệt theo processed_at.
create index outbox_event_done_idx on plt.outbox_event (processed_at) where status = 'DONE';

-- plt.outbox_stats đếm sự kiện FAILED mỗi lần quét: dòng FAILED hiếm nên index này nhỏ, không phải quét cả bảng.
create index outbox_event_failed_idx on plt.outbox_event (id) where status = 'FAILED';

-- plt.outbox_stats lấy tuổi của sự kiện PENDING cũ nhất (min(created_at)): index một phần theo created_at để lấy dòng đầu index,
-- không phải duyệt cả hàng chờ. Sự kiện đang chờ thử lại vẫn PENDING nên nằm trong cả hai index PENDING.
create index outbox_event_pending_created_idx on plt.outbox_event (created_at) where status = 'PENDING';

-- Cách ly tenant bằng Row-Level Security (ADR 0004, ADR 0011). Biểu thức policy phải đúng nguyên văn (SchemaLintIT kiểm).
alter table plt.outbox_event enable row level security;
alter table plt.outbox_event force row level security;
create policy outbox_event_tenant_isolation on plt.outbox_event
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- payload là bản sao nội dung nghiệp vụ (số tiền, đối tác…): role báo cáo đọc dữ liệu từ bảng gốc, không cần bản sao này
-- (docs/db/quy-uoc.md, mục Quyền). mep_app giữ đủ DML để ghi sự kiện và cập nhật trạng thái.
revoke select on plt.outbox_event from mep_readonly;

-- Ghi nhận handler nào đã xử lý xong sự kiện nào. Chỉ thêm từ phía ứng dụng nên không có version/updated_* và handled_at là
-- thời điểm tạo (ADR 0017), nhưng KHÔNG phải bảng chỉ-thêm theo nghĩa trigger plt.append_only(): dòng bị xóa theo khóa ngoại
-- (on delete cascade) khi job dọn xóa sự kiện DONE đã quá hạn lưu, nên không gắn trigger chặn xóa.
create table plt.outbox_handled (
    id         uuid         primary key,                     -- UUID v7 do ứng dụng sinh, không default (ADR 0010)
    tenant_id  uuid         not null,
    event_id   uuid         not null,                        -- id của plt.outbox_event
    handler    varchar(100) not null,                        -- tên handler (OutboxHandler.name)
    handled_at timestamptz  not null,                        -- ứng dụng đặt theo Clock
    -- Khóa ngoại ghép: dòng ghi nhận của tenant B không thể trỏ vào sự kiện của tenant A.
    constraint outbox_handled_event_fk foreign key (tenant_id, event_id)
        references plt.outbox_event (tenant_id, id) on delete cascade,
    -- Mỗi cặp (sự kiện, handler) tối đa một dòng: bảo đảm "đúng một lần cho mỗi handler". Cũng là index của khóa ngoại.
    constraint outbox_handled_event_handler_uq unique (tenant_id, event_id, handler)
);

alter table plt.outbox_handled enable row level security;
alter table plt.outbox_handled force row level security;
create policy outbox_handled_tenant_isolation on plt.outbox_handled
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Hàm liệt kê của worker đọc plt.outbox_event của mọi tenant: mep_cross_tenant bỏ qua RLS, chỉ cần quyền đọc đúng bảng này.
-- Role và quyền trên schema plt do V202611241000 cấp.
grant select on plt.outbox_event to mep_cross_tenant;

-- Hàm tạo bằng chính mep_cross_tenant (set role) để nó là chủ ngay từ đầu; mọi câu lệnh liên quan tới hàm nằm trong khối
-- set role ... reset role (xem V202611241000 và docs/db/quy-uoc.md, mục Hàm SECURITY DEFINER đa tenant).
set role mep_cross_tenant;

-- Liệt kê tối đa p_batch (kẹp 1..1000) sự kiện PENDING đã đến hạn (available_at <= p_now) của MỌI tenant, theo thứ tự
-- (available_at, id). Chỉ trả id, tenant và loại sự kiện: đủ để worker mở transaction đúng tenant rồi đọc nội dung dưới RLS.
-- Hàm KHÔNG khóa dòng và không đổi trạng thái: khóa trong hàm nhả ngay khi câu lệnh xong nên vô nghĩa; khóa dòng
-- (for update skip locked) làm trong transaction theo tenant của từng sự kiện, nên hai worker cùng lấy một lô vẫn không xử lý
-- trùng. Thời điểm do người gọi truyền (bean Clock), không dùng now() để test đặt được mốc.
create function plt.claim_outbox_events(p_now timestamptz, p_batch integer)
    returns table (event_id uuid, tenant_id uuid, event_type varchar)
    language sql
    security definer
    set search_path = pg_catalog, pg_temp
as $function$
    select e.id, e.tenant_id, e.event_type
    from plt.outbox_event e
    where e.status = 'PENDING'
      and e.available_at <= p_now
    order by e.available_at, e.id
    limit least(greatest(p_batch, 1), 1000)
$function$;

revoke all on function plt.claim_outbox_events(timestamptz, integer) from public;
grant execute on function plt.claim_outbox_events(timestamptz, integer) to mep_app;

comment on function plt.claim_outbox_events(timestamptz, integer) is 'Liệt kê (id, tenant, loại) tối đa p_batch (kẹp 1..1000) sự kiện outbox PENDING đã đến hạn (available_at <= p_now) của mọi tenant theo (available_at, id); không khóa, không đổi trạng thái; SECURITY DEFINER chủ mep_cross_tenant (bỏ qua RLS), chỉ mep_app được gọi (ADR 0016, ADR 0017)';

-- Số liệu tồn đọng cho người vận hành và metric của worker: pending là số sự kiện PENDING, KỂ CẢ sự kiện đang chờ thử lại
-- (available_at ở tương lai); failed là số sự kiện FAILED (dừng thử lại, chờ người xử lý); oldest_pending_at là created_at sớm
-- nhất của sự kiện PENDING (tuổi của sự kiện chưa xử lý lâu nhất, dùng cho cảnh báo độ trễ; null khi không có sự kiện nào chờ).
-- p_now hiện KHÔNG ảnh hưởng kết quả: giữ trong chữ ký để nhất quán với plt.claim_outbox_events và để dùng sau này. Mỗi giá trị
-- là một truy vấn con để dùng index một phần (outbox_event_pending_idx, outbox_event_pending_created_idx, outbox_event_failed_idx)
-- thay vì quét cả bảng đang giữ cả sự kiện DONE. Chỉ trả số đếm và một mốc thời gian, không trả dữ liệu của sự kiện nào.
create function plt.outbox_stats(p_now timestamptz)
    returns table (pending bigint, failed bigint, oldest_pending_at timestamptz)
    language sql
    security definer
    set search_path = pg_catalog, pg_temp
as $function$
    select
        (select count(*) from plt.outbox_event e where e.status = 'PENDING'),
        (select count(*) from plt.outbox_event e where e.status = 'FAILED'),
        (select min(e.created_at) from plt.outbox_event e where e.status = 'PENDING')
$function$;

revoke all on function plt.outbox_stats(timestamptz) from public;
grant execute on function plt.outbox_stats(timestamptz) to mep_app;

comment on function plt.outbox_stats(timestamptz) is 'Tồn đọng outbox của mọi tenant: pending (mọi PENDING, kể cả đang chờ thử lại), failed (FAILED), oldest_pending_at (created_at sớm nhất của PENDING, null nếu không có); p_now hiện không ảnh hưởng kết quả (giữ cho nhất quán, dùng sau này); SECURITY DEFINER chủ mep_cross_tenant (bỏ qua RLS), chỉ mep_app được gọi (ADR 0016, ADR 0017)';

reset role;

comment on table plt.outbox_event is 'Hàng đợi sự kiện (outbox): một dòng mỗi sự kiện, ghi cùng transaction với chứng từ phát sinh nó (PlatformApi.publish); worker xử lý theo từng cặp (sự kiện, handler), thử lại có giãn cách, hết số lần thì FAILED chờ người xử lý; sự kiện DONE giữ theo mep.outbox.retention rồi bị dọn (ADR 0002, ADR 0017)';
comment on column plt.outbox_event.event_type is 'Loại sự kiện dạng <module>.<Tên> (ví dụ tst.SampleVoucherApproved); handler đăng ký theo loại này';
comment on column plt.outbox_event.aggregate_type is 'Loại đối tượng phát sinh sự kiện, dạng <module>.<bảng> (ví dụ tst.sample_voucher)';
comment on column plt.outbox_event.aggregate_id is 'id của đối tượng phát sinh sự kiện, trong bảng của module nguồn (không khóa ngoại). Thứ tự sự kiện của cùng một aggregate KHÔNG được bảo đảm (ADR 0017)';
comment on column plt.outbox_event.payload is 'Nội dung sự kiện dạng JSON do PlatformJson ghi (BigDecimal là chuỗi, ngày ISO-8601), tối đa 65536 byte trước khi lưu; handler đọc khoan dung nên field thêm sau không làm hỏng sự kiện cũ';
comment on column plt.outbox_event.status is 'PENDING (chờ xử lý hoặc chờ thử lại) | DONE (mọi handler đã xong) | FAILED (hết số lần thử, chờ người xử lý)';
comment on column plt.outbox_event.attempts is 'Số lần xử lý đã thất bại; 0 khi mới ghi';
comment on column plt.outbox_event.available_at is 'Chỉ xử lý khi available_at <= giờ hiện tại: bằng giờ ghi lúc mới tạo, dời về sau mỗi lần thử lại thất bại (giãn cách tăng dần)';
comment on column plt.outbox_event.last_error is 'Tên lớp và thông điệp lỗi của lần thử gần nhất (cắt 2000 ký tự); không chứa thông điệp lỗi SQL';
comment on column plt.outbox_event.trace_id is 'traceId (32 hex) của request phát sinh sự kiện; null nếu ghi ngoài request';
comment on column plt.outbox_event.processed_at is 'Thời điểm sự kiện chuyển DONE; job dọn xóa sự kiện DONE theo cột này';

comment on table plt.outbox_handled is 'Ghi nhận handler nào đã xử lý xong sự kiện outbox nào; unique (tenant, sự kiện, handler) bảo đảm mỗi handler xử lý đúng một lần cho mỗi sự kiện. Chỉ thêm từ ứng dụng, xóa theo khóa ngoại cascade khi sự kiện bị dọn (ADR 0017)';
comment on column plt.outbox_handled.event_id is 'id của plt.outbox_event (khóa ngoại ghép cùng tenant_id, xóa theo)';
comment on column plt.outbox_handled.handler is 'Tên handler (OutboxHandler.name), dạng chữ thường và gạch ngang';
comment on column plt.outbox_handled.handled_at is 'Thời điểm handler xử lý xong, theo bean Clock; đóng vai trò thời điểm tạo của dòng';
