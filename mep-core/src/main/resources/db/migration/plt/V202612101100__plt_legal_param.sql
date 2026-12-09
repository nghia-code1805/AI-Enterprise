-- Tham số pháp lý có ngày hiệu lực plt.legal_param (mục 8, ADR 0006, ADR 0027) — module platform, schema plt.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md, docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.
--
-- Bảng GLOBAL: luật là của nhà nước, dùng chung mọi tenant, nên không có tenant_id và không có RLS. Vì vậy cũng không tenant nào
-- được ghi vào đó: ứng dụng (mep_app) chỉ đọc; thêm dòng đi qua hàm SECURITY DEFINER dành cho bên vận hành SaaS (client dịch vụ
-- có quyền operator.legal-param:create, ngoài plt.permission). Bảng chỉ thêm dòng: đổi luật là thêm dòng mới có effective_from,
-- không sửa hay xóa dòng cũ; sửa một dòng nhập sai là thêm dòng cùng (khóa, vùng, effective_from), dòng ghi sau (seq lớn hơn) thắng.

-- global: tham số pháp lý (thuế, bảo hiểm, lương tối thiểu, giảm trừ…) dùng chung mọi tenant; chỉ bên vận hành thêm dòng qua hàm SECURITY DEFINER
create table plt.legal_param (
    id             uuid          primary key,       -- UUID v7 do ứng dụng sinh; dòng nạp bằng migration dùng gen_random_uuid()
    seq            bigint        generated always as identity, -- thứ tự ghi: cùng (khóa, vùng, effective_from) thì dòng seq lớn hơn thắng
    param_key      varchar(100)  not null,          -- khóa chữ thường, các đoạn nối bằng dấu chấm, ví dụ si.pension_survivor.employee
    region         varchar(8),                      -- vùng (lương tối thiểu vùng I–IV); null: không phân theo vùng
    value          numeric(19,6) not null,          -- tối đa 6 chữ số thập phân; đơn vị ở cột unit
    unit           text          not null,          -- PERCENT (8 nghĩa là 8%) | VND | MULTIPLE (số lần)
    effective_from date          not null,          -- hiệu lực từ ngày này (gồm cả ngày này)
    effective_to   date,                            -- hết hiệu lực sau ngày này (gồm cả ngày này); null: đến khi có dòng mới thay
    source_doc     text          not null,          -- văn bản pháp luật căn cứ (số, điều); bắt buộc
    actor          varchar(100)  not null,          -- migration, hoặc client dịch vụ của bên vận hành đã thêm dòng
    created_at     timestamptz   not null,
    created_by     uuid          not null,
    constraint legal_param_key_ck check (param_key ~ '^[a-z][a-z0-9_]*(\.[a-z0-9_]+)*$'),
    constraint legal_param_region_ck check (region is null or region ~ '^[A-Z0-9-]{1,8}$'),
    constraint legal_param_unit_ck check (unit in ('PERCENT', 'VND', 'MULTIPLE')),
    constraint legal_param_value_ck check (value >= 0),
    constraint legal_param_vnd_whole_ck check (unit <> 'VND' or value = trunc(value)), -- tiền đồng không có phần lẻ (VND scale 0)
    constraint legal_param_period_ck check (effective_to is null or effective_to >= effective_from),
    constraint legal_param_seq_uq unique (seq)
);

-- Tra theo (khóa, vùng) và ngày hiệu lực: dòng có effective_from lớn nhất không quá ngày tra, rồi seq lớn nhất.
create index legal_param_lookup_idx on plt.legal_param (param_key, coalesce(region, ''), effective_from desc, seq desc);

comment on table plt.legal_param is 'global: tham số pháp lý có ngày hiệu lực (thuế, bảo hiểm, lương tối thiểu vùng, giảm trừ…), dùng chung mọi tenant; chỉ thêm dòng, đổi luật là thêm dòng mới; chỉ bên vận hành ghi, qua hàm SECURITY DEFINER (ADR 0006, ADR 0027)';
comment on column plt.legal_param.seq is 'Thứ tự ghi (identity): dòng cùng khóa, vùng, effective_from mà ghi sau thay thế dòng ghi trước (sửa dòng nhập sai)';
comment on column plt.legal_param.param_key is 'Khóa tham số, chữ thường nối bằng dấu chấm (ví dụ pit.deduction.self); mã chỉ khai khóa, không viết số vào code';
comment on column plt.legal_param.region is 'Vùng áp dụng (I, II, III, IV cho lương tối thiểu); null: không phân theo vùng';
comment on column plt.legal_param.value is 'Giá trị theo đơn vị ở cột unit: PERCENT là phần trăm (8 = 8%), VND là đồng, MULTIPLE là số lần';
comment on column plt.legal_param.unit is 'PERCENT | VND | MULTIPLE; một khóa giữ cùng một đơn vị qua mọi dòng (dịch vụ kiểm trước khi thêm)';
comment on column plt.legal_param.effective_from is 'Ngày bắt đầu hiệu lực (gồm cả ngày này); tra theo ngày nghiệp vụ của chứng từ hay kỳ lương, không theo ngày hệ thống';
comment on column plt.legal_param.effective_to is 'Ngày cuối cùng còn hiệu lực; null: đến khi có dòng mới thay. Chỉ dùng khi luật hết hiệu lực mà không có mức thay thế';
comment on column plt.legal_param.source_doc is 'Văn bản căn cứ, đối chiếu văn bản gốc trước khi dùng thật (mục 14)';
comment on column plt.legal_param.actor is 'Người thêm dòng: migration, hoặc client dịch vụ của bên vận hành (azp của token)';

-- Ứng dụng chỉ đọc: thêm dòng đi qua hàm bên dưới; sửa và xóa không ai làm được (trigger MEP03, kể cả chủ bảng).
revoke insert, update, delete, truncate on plt.legal_param from mep_app;

create trigger legal_param_append_only
    before update or delete on plt.legal_param
    for each row execute function plt.append_only();
create trigger legal_param_append_only_truncate
    before truncate on plt.legal_param
    for each statement execute function plt.append_only();

-- Hàm ghi chạy với quyền của mep_cross_tenant: chỉ cấp đúng insert cần.
grant insert on plt.legal_param to mep_cross_tenant;

-- Hàm tạo trong khối set role ... reset role để chủ là mep_cross_tenant (ADR 0016).
set role mep_cross_tenant;

-- Thêm một dòng tham số pháp lý; trả id. Chỉ chạy ngoài phạm vi tenant: request của người dùng một tenant, dù bị chiếm, không đổi
-- được luật của mọi tenant. Thời điểm và người ghi do người gọi truyền (Clock, danh tính hệ thống), không dùng now().
create function plt.add_legal_param(
    p_id uuid, p_key text, p_region text, p_value numeric, p_unit text, p_from date, p_to date, p_source text,
    p_actor text, p_by uuid, p_now timestamptz)
    returns uuid
    language plpgsql
    security definer
    set search_path = pg_catalog, pg_temp
as $function$
begin
    if nullif(current_setting('app.tenant_id', true), '') is not null then
        raise exception 'Chỉ bên vận hành (ngoài phạm vi tenant) được thêm tham số pháp lý' using errcode = '42501';
    end if;
    insert into plt.legal_param (id, param_key, region, value, unit, effective_from, effective_to, source_doc, actor, created_at, created_by)
    values (p_id, p_key, p_region, p_value, p_unit, p_from, p_to, p_source, p_actor, p_now, p_by);
    return p_id;
end
$function$;

revoke all on function plt.add_legal_param(uuid, text, text, numeric, text, date, date, text, text, uuid, timestamptz) from public;
grant execute on function plt.add_legal_param(uuid, text, text, numeric, text, date, date, text, text, uuid, timestamptz) to mep_app;
comment on function plt.add_legal_param(uuid, text, text, numeric, text, date, date, text, text, uuid, timestamptz) is 'Thêm một dòng plt.legal_param, trả id; từ chối khi đang ở phạm vi tenant (42501); các ràng buộc check của bảng kiểm khóa, vùng, đơn vị, giá trị, khoảng ngày; SECURITY DEFINER chủ mep_cross_tenant (ADR 0027)';

reset role;

-- Dữ liệu nạp sẵn cho 2026 theo bảng ở mục 8 của đặc tả (đối chiếu văn bản gốc trước khi dùng thật, mục 14). Nạp bằng migration nên
-- ghi trực tiếp (mep_owner là chủ bảng, không chịu REVOKE của mep_app); đổi luật về sau là dòng mới do bên vận hành thêm.
-- Không nạp: thuế suất GTGT (mục 3 nêu nhưng mục 8 không cho số; làm ở GĐ 1) và mức tham chiếu để tính trần lương đóng bảo hiểm
-- (mục 8 chỉ cho "20 lần mức tham chiếu", chưa có mức tham chiếu).
insert into plt.legal_param (id, param_key, region, value, unit, effective_from, effective_to, source_doc, actor, created_at, created_by) values
    -- Bảo hiểm xã hội, y tế, thất nghiệp, tai nạn lao động, kinh phí công đoàn (phần trăm của lương đóng bảo hiểm)
    (gen_random_uuid(), 'si.pension_survivor.employee',   null, 8,   'PERCENT', date '2026-01-01', null, 'Luật Bảo hiểm xã hội 2024 (hưu trí, tử tuất): người lao động đóng',        'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'si.pension_survivor.employer',   null, 14,  'PERCENT', date '2026-01-01', null, 'Luật Bảo hiểm xã hội 2024 (hưu trí, tử tuất): doanh nghiệp đóng',        'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'si.sickness_maternity.employer', null, 3,   'PERCENT', date '2026-01-01', null, 'Luật Bảo hiểm xã hội 2024 (ốm đau, thai sản): doanh nghiệp đóng',         'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'si.work_accident.employer',      null, 0.5, 'PERCENT', date '2026-01-01', null, 'NĐ 58/2020/NĐ-CP, sửa đổi bởi NĐ 158/2025/NĐ-CP (TNLĐ-BNN): mức thường',   'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'si.work_accident.employer_reduced', null, 0.3, 'PERCENT', date '2026-01-01', null, 'NĐ 58/2020/NĐ-CP, sửa đổi bởi NĐ 158/2025/NĐ-CP (TNLĐ-BNN): mức giảm khi được chấp thuận', 'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'hi.employee',                    null, 1.5, 'PERCENT', date '2026-01-01', null, 'NĐ 188/2025/NĐ-CP (bảo hiểm y tế): người lao động đóng',                    'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'hi.employer',                    null, 3,   'PERCENT', date '2026-01-01', null, 'NĐ 188/2025/NĐ-CP (bảo hiểm y tế): doanh nghiệp đóng',                      'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'ui.employee',                    null, 1,   'PERCENT', date '2026-01-01', null, 'Luật Việc làm 2025 (bảo hiểm thất nghiệp): người lao động đóng',            'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'ui.employer',                    null, 1,   'PERCENT', date '2026-01-01', null, 'Luật Việc làm 2025 (bảo hiểm thất nghiệp): doanh nghiệp đóng',              'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'union_fee.employer',             null, 2,   'PERCENT', date '2026-01-01', null, 'Luật Công đoàn (kinh phí công đoàn): doanh nghiệp đóng',                   'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    -- Trần lương đóng bảo hiểm xã hội: số lần mức tham chiếu (mức tham chiếu chưa nạp, xem ghi chú đầu phần dữ liệu)
    (gen_random_uuid(), 'si.wage_cap.multiple',           null, 20,  'MULTIPLE', date '2026-01-01', null, 'Luật Bảo hiểm xã hội 2024, Điều 31: trần bằng 20 lần mức tham chiếu',       'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    -- Lương tối thiểu vùng (đồng/tháng)
    (gen_random_uuid(), 'min_wage.monthly',               'I',   5310000, 'VND', date '2026-01-01', null, 'NĐ 293/2025/NĐ-CP: lương tối thiểu tháng vùng I',   'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'min_wage.monthly',               'II',  4730000, 'VND', date '2026-01-01', null, 'NĐ 293/2025/NĐ-CP: lương tối thiểu tháng vùng II',  'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'min_wage.monthly',               'III', 4140000, 'VND', date '2026-01-01', null, 'NĐ 293/2025/NĐ-CP: lương tối thiểu tháng vùng III', 'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'min_wage.monthly',               'IV',  3700000, 'VND', date '2026-01-01', null, 'NĐ 293/2025/NĐ-CP: lương tối thiểu tháng vùng IV',  'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    -- Giảm trừ gia cảnh (đồng/tháng)
    (gen_random_uuid(), 'pit.deduction.self',             null, 15500000, 'VND', date '2026-01-01', null, 'NQ 110/2025/UBTVQH15: giảm trừ gia cảnh cho bản thân',               'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'pit.deduction.dependent',        null, 6200000,  'VND', date '2026-01-01', null, 'NQ 110/2025/UBTVQH15: giảm trừ gia cảnh cho mỗi người phụ thuộc',    'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    -- Biểu thuế TNCN lũy tiến từng phần cho tiền lương (thu nhập tính thuế/tháng): bậc N áp cho phần thu nhập vượt floor của bậc N
    (gen_random_uuid(), 'pit.bracket.1.floor',            null, 0,         'VND',     date '2026-01-01', null, 'Luật Thuế thu nhập cá nhân 109/2025/QH15: bậc 1 từ 0 đ',        'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'pit.bracket.1.rate',             null, 5,         'PERCENT', date '2026-01-01', null, 'Luật Thuế thu nhập cá nhân 109/2025/QH15: bậc 1 đến 10 triệu', 'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'pit.bracket.2.floor',            null, 10000000,  'VND',     date '2026-01-01', null, 'Luật Thuế thu nhập cá nhân 109/2025/QH15: bậc 2 từ 10 triệu',   'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'pit.bracket.2.rate',             null, 10,        'PERCENT', date '2026-01-01', null, 'Luật Thuế thu nhập cá nhân 109/2025/QH15: bậc 2 từ 10 đến 30 triệu', 'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'pit.bracket.3.floor',            null, 30000000,  'VND',     date '2026-01-01', null, 'Luật Thuế thu nhập cá nhân 109/2025/QH15: bậc 3 từ 30 triệu',   'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'pit.bracket.3.rate',             null, 20,        'PERCENT', date '2026-01-01', null, 'Luật Thuế thu nhập cá nhân 109/2025/QH15: bậc 3 từ 30 đến 60 triệu', 'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'pit.bracket.4.floor',            null, 60000000,  'VND',     date '2026-01-01', null, 'Luật Thuế thu nhập cá nhân 109/2025/QH15: bậc 4 từ 60 triệu',   'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'pit.bracket.4.rate',             null, 30,        'PERCENT', date '2026-01-01', null, 'Luật Thuế thu nhập cá nhân 109/2025/QH15: bậc 4 từ 60 đến 100 triệu', 'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'pit.bracket.5.floor',            null, 100000000, 'VND',     date '2026-01-01', null, 'Luật Thuế thu nhập cá nhân 109/2025/QH15: bậc 5 từ 100 triệu', 'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'pit.bracket.5.rate',             null, 35,        'PERCENT', date '2026-01-01', null, 'Luật Thuế thu nhập cá nhân 109/2025/QH15: bậc 5 trên 100 triệu', 'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    -- Hệ số tăng ca theo Bộ luật Lao động 2019 (hiệu lực từ 01/01/2021), tính bằng phần trăm tiền lương giờ bình thường
    (gen_random_uuid(), 'overtime.weekday',               null, 150, 'PERCENT', date '2021-01-01', null, 'Bộ luật Lao động 2019: làm thêm ngày thường', 'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'overtime.weekly_rest',           null, 200, 'PERCENT', date '2021-01-01', null, 'Bộ luật Lao động 2019: làm thêm ngày nghỉ hằng tuần', 'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000'),
    (gen_random_uuid(), 'overtime.holiday',               null, 300, 'PERCENT', date '2021-01-01', null, 'Bộ luật Lao động 2019: làm thêm ngày lễ, tết', 'migration', timestamptz '2026-12-10 00:00:00+07', '00000000-0000-0000-0000-000000000000');

-- Quyền sửa tham số pháp lý không còn ở danh mục của tenant (ADR 0027): luật dùng chung mọi tenant, một vai trò của tenant mà giữ quyền
-- này thì đổi được luật của mọi tenant khác. Bên vận hành dùng operator.legal-param:create (ngoài plt.permission). Gỡ cả dòng giao
-- quyền này cho vai trò nào đã giữ: role_permission chịu FORCE RLS nên xóa qua mep_cross_tenant (bỏ qua RLS), cấp quyền xóa tạm thời.
grant select, delete on plt.role_permission to mep_cross_tenant;
grant select on plt.permission to mep_cross_tenant;
set role mep_cross_tenant;
delete from plt.role_permission
 where permission_id in (select id from plt.permission where code = 'platform.legal-param:update');
reset role;
revoke select, delete on plt.role_permission from mep_cross_tenant;
revoke select on plt.permission from mep_cross_tenant;

delete from plt.permission where code = 'platform.legal-param:update';
