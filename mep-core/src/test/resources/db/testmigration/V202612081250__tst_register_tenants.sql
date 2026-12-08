-- Đăng ký hai tenant mẫu của test (A và B, khớp TenantFixtures và realm-mep.json) ở sổ tenant plt.tenant (ADR 0021): tenant chưa
-- đăng ký bị từ chối ở mỗi request của người dùng, nên mọi test đi qua chuỗi filter dùng hai tenant này mà không tự đăng ký.
-- Đã đánh dấu khởi tạo xong (provisioned_at) để không có vai trò mẫu nào tự xuất hiện trong dữ liệu của test.
-- FORCE RLS áp cả mep_owner: phải đặt app.tenant_id trước khi ghi (ADR 0011).

select set_config('app.tenant_id', '0193a000-0000-7000-8000-00000000000a', true);
insert into plt.tenant (id, tenant_id, code, name, status, plan_code, version, created_at, created_by, updated_at, updated_by,
                        provisioned_at)
values ('0193a000-0000-7000-8000-00000000000a', '0193a000-0000-7000-8000-00000000000a', 'tenant-a', 'Doanh nghiệp mẫu A',
        'ACTIVE', 'STANDARD', 0, '2026-01-01T00:00:00Z', '00000000-0000-0000-0000-000000000000',
        '2026-01-01T00:00:00Z', '00000000-0000-0000-0000-000000000000', '2026-01-01T00:00:00Z');

select set_config('app.tenant_id', '0193a000-0000-7000-8000-00000000000b', true);
insert into plt.tenant (id, tenant_id, code, name, status, plan_code, version, created_at, created_by, updated_at, updated_by,
                        provisioned_at)
values ('0193a000-0000-7000-8000-00000000000b', '0193a000-0000-7000-8000-00000000000b', 'tenant-b', 'Doanh nghiệp mẫu B',
        'ACTIVE', 'STANDARD', 0, '2026-01-01T00:00:00Z', '00000000-0000-0000-0000-000000000000',
        '2026-01-01T00:00:00Z', '00000000-0000-0000-0000-000000000000', '2026-01-01T00:00:00Z');
