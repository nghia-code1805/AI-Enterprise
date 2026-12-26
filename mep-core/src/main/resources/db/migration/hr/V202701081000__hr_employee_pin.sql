-- PIN của công nhân ở trạm xưởng (GĐ 5 lát 7a, ADR 0066, thiết kế lát 7 mục 4).
-- PIN chỉ sáu số nên mã băm vẫn dò được nếu lộ: role báo cáo mep_readonly không đọc.

create table hr.employee_pin (
    id              uuid          primary key,
    tenant_id       uuid          not null,
    employee_id     uuid          not null,
    pin_hash        varchar(100)  not null check (pin_hash <> ''), -- BCrypt, muối riêng từng người
    change_required boolean       not null,                -- còn là PIN được cấp: phải đổi ở trạm trước khi ghi việc
    failed_attempts integer       not null check (failed_attempts >= 0), -- số lần sai liên tiếp
    locked_until    timestamptz,                           -- khóa tạm sau năm lần sai, tự mở
    version         bigint        not null,
    created_at      timestamptz   not null,
    created_by      uuid          not null,
    updated_at      timestamptz   not null,
    updated_by      uuid          not null,
    constraint employee_pin_employee_fk foreign key (tenant_id, employee_id) references hr.employee (tenant_id, id)
);
create unique index employee_pin_employee_uq on hr.employee_pin (tenant_id, employee_id);
alter table hr.employee_pin enable row level security;
alter table hr.employee_pin force row level security;
create policy employee_pin_tenant_isolation on hr.employee_pin
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
revoke select on hr.employee_pin from mep_readonly;
comment on table hr.employee_pin is 'PIN ở trạm xưởng, mỗi nhân viên một dòng; chỉ dùng để ghi việc của chính mình, không mở được quyền nào khác. Thu hồi là xóa dòng';
