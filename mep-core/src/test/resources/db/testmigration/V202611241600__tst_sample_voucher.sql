-- Chỉ dùng cho test (nạp qua MepTestDatabaseConfiguration, không có trong JAR chạy thật): chứng từ mẫu theo đúng khung bảng
-- --document của docs/db/quy-uoc.md (cột chứng từ, ba trigger chặn xóa/sửa/lùi trạng thái, đầu – dòng với khóa ngoại ghép), để kiểm
-- khung chứng từ DocumentEntity/DocumentLifecycle (ADR 0017) trên PostgreSQL thật trước khi có chứng từ nghiệp vụ ở GĐ 1–2.
create table tst.sample_voucher (
    id               uuid        primary key,       -- UUID v7 do ứng dụng sinh, không default (ADR 0010)
    tenant_id        uuid        not null,
    org_unit_id      uuid        not null,          -- pháp nhân/chi nhánh (phạm vi dữ liệu); id của md.org_unit, không khóa ngoại
    doc_date         date        not null,          -- ngày chứng từ: quyết định kỳ kế toán và tham số pháp lý
    doc_no           varchar(30),                   -- cấp KHI DUYỆT theo tenant + loại + năm; null khi còn nháp
    status           text        not null default 'DRAFT'
                     check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),
    reversal_of_id   uuid,                          -- chứng từ bị đảo, nếu đây là chứng từ đảo
    retention_class  varchar(4)  not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),
    retention_until  date,                          -- cuối năm dương lịch chứa chứng từ + số năm lưu trữ (mục 12)
    content_hash     char(64),                      -- SHA-256 khi ghi sổ (mục 12.2)
    code             varchar(30) not null,
    amount           numeric(19,0) not null,
    version          bigint      not null,          -- khóa lạc quan (@Version)
    created_at       timestamptz not null,          -- ứng dụng đặt theo Clock, không default now()
    created_by       uuid        not null,
    updated_at       timestamptz not null,
    updated_by       uuid        not null
);

-- Đích của khóa ngoại ghép (tenant_id, id) từ bảng dòng; cũng là index bắt đầu bằng tenant_id nên không cần index theo tenant riêng.
alter table tst.sample_voucher add constraint sample_voucher_tenant_id_uq unique (tenant_id, id);

-- Số chứng từ duy nhất trong tenant: số mẫu có dạng SV-<năm>-<số tăng dần> nhưng bộ đếm của bộ cấp số mẫu chạy chung mọi năm,
-- nên chỉ cần (tenant, số) duy nhất, không cần thêm năm vào khóa. Bộ cấp số thật của GĐ 0 theo (tenant, loại, năm) sẽ tự quyết định khóa của nó.
create unique index sample_voucher_doc_no_uq on tst.sample_voucher (tenant_id, doc_no) where doc_no is not null;

-- Cách ly tenant bằng Row-Level Security (ADR 0004, ADR 0011). FORCE để chủ bảng (mep_owner) cũng chịu policy;
-- biến phiên rỗng hoặc chưa đặt thì không thấy dòng nào.
alter table tst.sample_voucher enable row level security;
alter table tst.sample_voucher force row level security;
create policy sample_voucher_tenant_isolation on tst.sample_voucher
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Không xóa cứng, không sửa khi đã ghi sổ, không lùi trạng thái đã duyệt (mục 12.2): hàm trigger dùng chung của plt
-- (SQLSTATE MEP01, MEP02, MEP04). Trigger before chạy theo thứ tự tên: _forbid_change_when_posted đứng trước
-- _forbid_status_regression để dòng POSTED báo MEP02 trước.
create trigger sample_voucher_forbid_delete before delete on tst.sample_voucher
    for each row execute function plt.forbid_delete_unless_draft();
create trigger sample_voucher_forbid_change_when_posted before update on tst.sample_voucher
    for each row execute function plt.forbid_change_when_posted();
create trigger sample_voucher_forbid_status_regression before update on tst.sample_voucher
    for each row execute function plt.forbid_status_regression();

comment on table tst.sample_voucher is 'Chứng từ mẫu của test theo khung --document: vòng đời Nháp, Chờ duyệt, Đã duyệt, Đã ghi sổ, số chứng từ cấp khi duyệt, hạn lưu và mã băm';

create table tst.sample_voucher_line (
    id                 uuid          primary key,
    tenant_id          uuid          not null,
    sample_voucher_id  uuid          not null,
    line_no            integer       not null,
    quantity           numeric(19,4) not null,
    unit_price         numeric(19,4) not null,
    amount             numeric(19,0) not null,
    version            bigint        not null,
    created_at         timestamptz   not null,
    created_by         uuid          not null,
    updated_at         timestamptz   not null,
    updated_by         uuid          not null,
    -- Khóa ngoại ghép (tenant_id, đầu): dòng và đầu buộc cùng tenant (PostgreSQL kiểm tham chiếu bỏ qua RLS).
    constraint sample_voucher_line_voucher_fk
        foreign key (tenant_id, sample_voucher_id) references tst.sample_voucher (tenant_id, id)
);

-- Một index bắt đầu bằng đúng các cột của khóa ngoại vừa phục vụ khóa ngoại, vừa đảm bảo số dòng không trùng.
create unique index sample_voucher_line_voucher_no_uq on tst.sample_voucher_line (tenant_id, sample_voucher_id, line_no);

alter table tst.sample_voucher_line enable row level security;
alter table tst.sample_voucher_line force row level security;
create policy sample_voucher_line_tenant_isolation on tst.sample_voucher_line
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Đầu đã ghi sổ thì dòng không thêm, không sửa, không xóa (MEP02); tham số là bảng đầu (có schema) và cột trỏ về đầu.
create trigger sample_voucher_line_forbid_change_when_header_posted
    before insert or update or delete on tst.sample_voucher_line
    for each row execute function plt.forbid_line_change_when_header_posted('tst.sample_voucher', 'sample_voucher_id');

comment on table tst.sample_voucher_line is 'Dòng của chứng từ mẫu (test): bảng dòng theo mẫu đầu – dòng, khóa ngoại ghép về đầu và trigger chặn sửa dòng khi đầu đã ghi sổ';
