-- Khung job của worker (ADR 0017): khóa chạy job giữa nhiều bản core-worker (ShedLock) và nhật ký mỗi lần chạy job.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md và docs/db/quy-uoc.md. Luôn ghi rõ schema.

-- global: khóa job theo lịch dùng chung mọi tenant; ShedLock đọc ghi bảng này theo tên cột cố định nên khóa chính là name, không phải id uuid, và hai cột thời điểm là timestamp (UTC) chứ không phải timestamptz, đúng DDL PostgreSQL của ShedLock (SchemaLintIT miễn bảng này)
create table plt.shedlock (
    name       varchar(64)  primary key,  -- tên job, khớp @SchedulerLock(name = ...)
    lock_until timestamp    not null,     -- giữ khóa đến lúc này, giờ UTC (ShedLock usingDbTime ghi timezone('utc', CURRENT_TIMESTAMP))
    locked_at  timestamp    not null,     -- giờ UTC như trên
    locked_by  varchar(255) not null      -- tên máy chạy job
);

-- global: nhật ký lần chạy job của worker, không thuộc tenant nào (job quét mọi tenant); chỉ tên job, số đếm và lỗi, không có dữ liệu nghiệp vụ
create table plt.job_run (
    id              uuid         primary key,   -- UUID v7 do ứng dụng sinh, không default (ADR 0010)
    job_name        varchar(100) not null,      -- tên job, ví dụ idempotency-purge
    instance_id     varchar(100) not null,      -- tiến trình worker chạy lần này (máy và mã tiến trình)
    started_at      timestamptz  not null,      -- giờ bean Clock
    finished_at     timestamptz,                -- null khi đang chạy
    status          text         not null check (status in ('RUNNING', 'SUCCEEDED', 'FAILED')),
    processed_count bigint,                     -- số dòng/việc đã xử lý, null khi chưa xong hoặc thất bại
    error_message   text,                       -- khi FAILED: tên lớp và thông điệp lỗi, hoặc chỉ tên lớp và SQLState nếu có lỗi SQL (cắt 2000 ký tự)
    trace_id        varchar(32)                 -- traceId trong log của lần chạy này
);

-- Xem lịch sử một job từ mới đến cũ.
create index job_run_job_name_started_idx on plt.job_run (job_name, started_at desc);

comment on table plt.shedlock is 'global: khóa job theo lịch giữa nhiều bản core-worker (ShedLock, giờ database); mỗi job một dòng, hết hạn tự nhả (ADR 0017)';
comment on column plt.shedlock.name is 'Tên job, khớp tên trong @SchedulerLock';
comment on column plt.shedlock.lock_until is 'Giữ khóa đến thời điểm này, giờ UTC dạng timestamp không múi giờ (ShedLock ghi timezone(''utc'', CURRENT_TIMESTAMP)); quá thì bản worker khác chạy được job. Cố ý không phải timestamptz: so sánh timestamp với timestamp không đổi theo múi giờ của phiên, nên máy worker nào cũng như nhau';
comment on column plt.shedlock.locked_at is 'Thời điểm lấy khóa lần gần nhất, giờ UTC dạng timestamp không múi giờ';
comment on column plt.shedlock.locked_by is 'Tên máy đang giữ khóa';

comment on table plt.job_run is 'global: nhật ký mỗi lần chạy job của worker (RUNNING rồi SUCCEEDED hoặc FAILED), giữ theo mep.jobs.job-run-purge.retention rồi job job-run-purge dọn (ADR 0017)';
comment on column plt.job_run.job_name is 'Tên job (idempotency-purge, outbox-purge, change-feed-purge, job-run-purge…)';
comment on column plt.job_run.instance_id is 'Tiến trình worker chạy lần này: tên máy và mã tiến trình';
comment on column plt.job_run.started_at is 'Thời điểm bắt đầu lần chạy, theo bean Clock';
comment on column plt.job_run.finished_at is 'Thời điểm kết thúc; null khi đang chạy (hoặc worker chết giữa chừng)';
comment on column plt.job_run.status is 'RUNNING | SUCCEEDED | FAILED';
comment on column plt.job_run.processed_count is 'Số dòng hay việc job đã xử lý khi thành công';
comment on column plt.job_run.error_message is 'Lỗi làm lần chạy FAILED, cắt 2000 ký tự: tên lớp và thông điệp; riêng lỗi có SQLException trong chuỗi nguyên nhân thì chỉ tên lớp và SQLState, vì thông điệp SQL có thể mang giá trị dòng của một tenant mà bảng này chung, không có RLS (chi tiết ở log ERROR của worker)';
comment on column plt.job_run.trace_id is 'traceId (32 hex) của lần chạy, để tìm dòng log tương ứng';
