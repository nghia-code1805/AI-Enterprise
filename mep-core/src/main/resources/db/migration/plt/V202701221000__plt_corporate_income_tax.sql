-- Thuế thu nhập doanh nghiệp (ADR 0071, đợt bổ sung lát 5b): đơn vị tham số YEARS, bảy tham số cit.*, quyền của chứng từ thuế.
-- [CM] Chưa đối chiếu văn bản gốc (docs/phases/bo-sung/thiet-ke-lat-5.md mục 2); mức mới hoặc số sửa là dòng mới theo ngày hiệu lực.

alter table plt.legal_param drop constraint legal_param_unit_ck;
alter table plt.legal_param add constraint legal_param_unit_ck check (unit in ('PERCENT', 'VND', 'MULTIPLE', 'HOURS', 'DAYS', 'YEARS'));
comment on column plt.legal_param.value is 'Giá trị theo đơn vị ở cột unit: PERCENT là phần trăm (8 = 8%), VND là đồng, MULTIPLE là số lần, HOURS là số giờ, DAYS là số ngày, YEARS là số năm';
comment on column plt.legal_param.unit is 'PERCENT | VND | MULTIPLE | HOURS | DAYS | YEARS; một khóa giữ cùng một đơn vị qua mọi dòng (dịch vụ kiểm trước khi thêm)';

insert into plt.legal_param (id, param_key, region, value, unit, effective_from, effective_to, source_doc, actor, created_at, created_by) values
    (gen_random_uuid(), 'cit.rate.standard',    null, 20,          'PERCENT', date '2026-01-01', null, 'Luật Thuế thu nhập doanh nghiệp 67/2025/QH15; NĐ 320/2025/NĐ-CP, Điều 11: thuế suất phổ thông 20%', 'migration', timestamptz '2027-01-22 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'cit.rate.small',       null, 17,          'PERCENT', date '2026-01-01', null, 'NĐ 320/2025/NĐ-CP, Điều 11: 17% khi tổng doanh thu năm trước trên 3 tỷ đến 50 tỷ đồng', 'migration', timestamptz '2027-01-22 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'cit.rate.micro',       null, 15,          'PERCENT', date '2026-01-01', null, 'NĐ 320/2025/NĐ-CP, Điều 11: 15% khi tổng doanh thu năm trước không quá 3 tỷ đồng', 'migration', timestamptz '2027-01-22 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'cit.revenue.small',    null, 50000000000, 'VND',     date '2026-01-01', null, 'NĐ 320/2025/NĐ-CP, Điều 11: ngưỡng doanh thu năm trước của mức 17%', 'migration', timestamptz '2027-01-22 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'cit.revenue.micro',    null, 3000000000,  'VND',     date '2026-01-01', null, 'NĐ 320/2025/NĐ-CP, Điều 11: ngưỡng doanh thu năm trước của mức 15%', 'migration', timestamptz '2027-01-22 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'cit.loss_carry.years', null, 5,           'YEARS',   date '2026-01-01', null, 'NĐ 320/2025/NĐ-CP, Điều 7: chuyển lỗ tối đa 5 năm kể từ năm sau năm phát sinh lỗ', 'migration', timestamptz '2027-01-22 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'cit.provisional.min',  null, 80,          'PERCENT', date '2026-01-01', null, 'NĐ 252/2026/NĐ-CP, Điều 24: tổng số tạm nộp bốn quý không thấp hơn 80% số quyết toán năm', 'migration', timestamptz '2027-01-22 00:00:00+07', '00000000-0000-0000-0000-000000000000');

-- Tenant đã có phải giao tay quyền mới cho vai trò.
insert into plt.permission (id, code, module, feature, action, sensitive, requires_mfa, description) values
    (gen_random_uuid(), 'accounting.income-tax:read',    'accounting', 'income-tax', 'read',    false, false, 'Xem chứng từ thuế thu nhập doanh nghiệp và bảng theo dõi năm'),
    (gen_random_uuid(), 'accounting.income-tax:create',  'accounting', 'income-tax', 'create',  false, false, 'Lập, sửa, tính lại, trình và đảo chứng từ thuế thu nhập doanh nghiệp'),
    (gen_random_uuid(), 'accounting.income-tax:approve', 'accounting', 'income-tax', 'approve', false, false, 'Duyệt chứng từ thuế thu nhập doanh nghiệp');
