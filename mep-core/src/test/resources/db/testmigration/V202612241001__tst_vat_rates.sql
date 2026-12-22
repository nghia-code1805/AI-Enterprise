-- Thuế suất GTGT cho test (GĐ 2, thiết kế mục 3): ở môi trường thật bên vận hành ghi qua /api/operator/legal-params (ADR 0027).
-- Hiệu lực từ 2000-01-01 để mọi ngày chứng từ của test có thuế suất. plt.legal_param không có tenant_id nên không cần app.tenant_id.
-- Test ca chuyển giao thêm dòng có ngày hiệu lực ở xa trong tương lai, không đổi các dòng này.

insert into plt.legal_param (id, param_key, region, value, unit, effective_from, effective_to, source_doc, actor, created_at, created_by) values
    (gen_random_uuid(), 'vat.rate.standard', null, 10, 'PERCENT', date '2000-01-01', null, 'Dữ liệu test: thuế suất GTGT phổ thông', 'migration', timestamptz '2026-12-24 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'vat.rate.reduced',  null, 5,  'PERCENT', date '2000-01-01', null, 'Dữ liệu test: thuế suất GTGT ưu đãi',   'migration', timestamptz '2026-12-24 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'vat.rate.zero',     null, 0,  'PERCENT', date '2000-01-01', null, 'Dữ liệu test: thuế suất GTGT 0%',       'migration', timestamptz '2026-12-24 00:00:00+07', '00000000-0000-0000-0000-000000000000');
