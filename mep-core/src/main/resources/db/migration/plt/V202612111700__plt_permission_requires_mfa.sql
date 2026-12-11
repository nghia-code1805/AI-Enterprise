-- Đăng nhập hai lớp theo quyền (mục 10.5, ADR 0023) — module platform, schema plt.
-- Cột requires_mfa đánh dấu quyền mà lõi chỉ cho dùng khi token của request đã qua MFA (acr và auth_time, step-up theo RFC 9470).
-- Danh mục quyền là bảng global do migration ghi; mã nào cần MFA ghi cùng migration thêm quyền (ADR 0023, mục 2).

alter table plt.permission add column requires_mfa boolean not null default false;

comment on column plt.permission.requires_mfa is 'true: lõi chỉ cho dùng quyền này khi token của request đã qua đăng nhập hai lớp (acr đạt mức và auth_time còn trong max-age); chưa thỏa thì 401 step-up theo RFC 9470 (ADR 0023). Client dịch vụ không được giữ quyền này';

-- Các mã đã có trong danh mục thuộc nhóm của ADR 0023, mục 2. Mã của chức năng chưa làm (finance.payment:approve,
-- hr.payroll:approve, ...) do module làm chức năng đó thêm cùng migration thêm quyền, đặt requires_mfa = true.
update plt.permission set requires_mfa = true where code in (
    'accounting.period:approve',
    'accounting.period:reopen',
    'platform.user:create',
    'platform.user:update',
    'platform.role:create',
    'platform.role:update',
    'platform.user-role:create',
    'platform.user-role:cancel',
    'platform.user-role:approve',
    'platform.account-request:create',
    'masterdata.supplier-bank-account:update',
    'platform.approval-flow:create',
    'platform.approval-flow:update',
    'platform.tenant-setting:update',
    'platform.separation-exception:approve'
);
