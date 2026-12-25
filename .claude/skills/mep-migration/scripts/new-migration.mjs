#!/usr/bin/env node
/**
 * Tạo file migration Flyway đúng quy ước ADR 0005.
 *
 *   node .claude/skills/mep-migration/scripts/new-migration.mjs <schema> <mo_ta_snake_case> [--table <ten_bang>] [--document] [--dry-run]
 *
 *   <schema>      một trong: plt md sal pur inv mfg qms hr acc fin bi mnt
 *   <mo_ta>       snake_case ASCII, ví dụ create_sales_order
 *   --table       thêm khung bảng nghiệp vụ theo docs/db/quy-uoc.md: id uuid, tenant_id, cột audit not null không default,
 *                 version bigint, RLS (enable + force + policy nullif), comment bảng
 *   --document    như --table, thêm cột chứng từ (trạng thái text + check, số, ngày, lưu trữ, mã băm) và ba trigger dùng
 *                 hàm chung plt.forbid_delete_unless_draft() / plt.forbid_change_when_posted() /
 *                 plt.forbid_status_regression(), kèm dòng mẫu gắn plt.forbid_line_change_when_header_posted() cho bảng dòng
 *   --dry-run     chỉ in đường dẫn và nội dung, không ghi file
 *
 * Phiên bản = thời điểm hiện tại yyyyMMddHHmm (giờ máy), luôn lớn hơn mọi phiên bản đã có trong repo,
 * để thứ tự migration là thứ tự thời gian chung cho mọi module.
 */
import { existsSync, mkdirSync, readdirSync, writeFileSync } from 'node:fs';
import { dirname, join, relative, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..', '..', '..');
const BASE = join(ROOT, 'mep-core', 'src', 'main', 'resources', 'db', 'migration');
const MODULE_OF = {
  plt: 'platform', md: 'masterdata', sal: 'sales', pur: 'purchasing', inv: 'inventory',
  mfg: 'manufacturing', qms: 'quality', hr: 'hr', acc: 'accounting', fin: 'finance', bi: 'reporting', mnt: 'maintenance',
};

const args = process.argv.slice(2);
const flag = (name) => args.includes(name);
const option = (name) => {
  const k = args.indexOf(name);
  return k >= 0 ? args[k + 1] : undefined;
};
const positional = args.filter((a, k) => !a.startsWith('--') && args[k - 1] !== '--table');
const [schema, description] = positional;

if (!schema || !description) fail('Cách dùng: new-migration.mjs <schema> <mo_ta_snake_case> [--table <ten_bang>] [--document] [--dry-run]');
if (!(schema in MODULE_OF)) fail(`Schema "${schema}" không hợp lệ. Chọn một trong: ${Object.keys(MODULE_OF).join(', ')}.`);
if (!/^[a-z][a-z0-9_]*$/.test(description)) fail('Mô tả phải là snake_case ASCII (chữ thường, số, gạch dưới), ví dụ create_sales_order.');

const document = flag('--document');
const table = option('--table') ?? (document ? fail('--document cần đi kèm --table <ten_bang>.') : undefined);
if (table !== undefined && !/^[a-z][a-z0-9_]*$/.test(table)) fail('Tên bảng phải là snake_case ASCII, không kèm schema.');

const version = nextVersion();
const fileName = `V${version}__${schema}_${description}.sql`;
const target = join(BASE, schema, fileName);
if (existsSync(target)) fail(`Đã có file ${relative(ROOT, target)}.`);

const content = render();
if (flag('--dry-run')) {
  process.stdout.write(`${relative(ROOT, target).split('\\').join('/')}\n\n${content}`);
} else {
  mkdirSync(dirname(target), { recursive: true });
  writeFileSync(target, content);
  process.stdout.write(`${relative(ROOT, target).split('\\').join('/')}\n`);
}

function nextVersion() {
  let latest = 0;
  if (existsSync(BASE)) {
    for (const dir of readdirSync(BASE, { withFileTypes: true })) {
      if (!dir.isDirectory()) continue;
      for (const f of readdirSync(join(BASE, dir.name))) {
        const m = /^V(\d{12})__/.exec(f);
        if (m) latest = Math.max(latest, Number(m[1]));
      }
    }
  }
  let candidate = new Date();
  candidate.setSeconds(0, 0);
  if (latest && stamp(candidate) <= latest) {
    const s = String(latest);
    const last = new Date(+s.slice(0, 4), +s.slice(4, 6) - 1, +s.slice(6, 8), +s.slice(8, 10), +s.slice(10, 12));
    candidate = new Date(last.getTime() + 60_000);
  }
  return String(stamp(candidate));
}

function stamp(d) {
  const p = (n) => String(n).padStart(2, '0');
  return Number(`${d.getFullYear()}${p(d.getMonth() + 1)}${p(d.getDate())}${p(d.getHours())}${p(d.getMinutes())}`);
}

function render() {
  const header = [
    `-- ${description.replaceAll('_', ' ')} — module ${MODULE_OF[schema]}, schema ${schema}.`,
    '-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md và docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.',
  ];
  if (!table) return `${header.join('\n')}\n\n`;

  const t = `${schema}.${table}`;
  const documentColumns = document ? [
    '    org_unit_id      uuid        not null,          -- pháp nhân/chi nhánh (phạm vi dữ liệu); id của md.org_unit, không khóa ngoại',
    '    doc_date         date        not null,          -- ngày chứng từ: quyết định kỳ kế toán và tham số pháp lý',
    '    doc_no           varchar(30),                   -- cấp KHI DUYỆT theo tenant + loại + năm; null khi còn nháp',
    "    status           text        not null default 'DRAFT'",
    "                     check (status in ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'POSTED')),",
    '    reversal_of_id   uuid,                          -- chứng từ bị đảo, nếu đây là chứng từ đảo',
    "    retention_class  varchar(4)  not null default 'R10' check (retention_class in ('R5', 'R10', 'PERM')),",
    '    retention_until  date,                          -- cuối năm tài chính chứa chứng từ + số năm lưu trữ (mục 12)',
    '    content_hash     char(64),                      -- SHA-256 khi ghi sổ (mục 12.2)',
    '    -- thêm cột nghiệp vụ: tiền VND numeric(19,0); đơn giá, số lượng numeric(19,4)',
  ] : [
    '    -- org_unit_id   uuid        not null,          -- bật nếu cần phạm vi dữ liệu theo đơn vị',
    '    -- thêm cột nghiệp vụ: tiền VND numeric(19,0); đơn giá, số lượng numeric(19,4)',
  ];
  const lines = [
    ...header,
    '',
    `create table ${t} (`,
    '    id               uuid        primary key,       -- UUID v7 do ứng dụng sinh, không default (ADR 0010)',
    '    tenant_id        uuid        not null,',
    ...documentColumns,
    '    version          bigint      not null,          -- khóa lạc quan (@Version)',
    '    created_at       timestamptz not null,          -- ứng dụng đặt theo Clock, không default now()',
    '    created_by       uuid        not null,',
    '    updated_at       timestamptz not null,',
    '    updated_by       uuid        not null',
    ');',
    '',
    '-- Bảng đầu của một chứng từ có bảng dòng: bỏ dấu -- ở dòng dưới để bảng dòng khai khóa ngoại ghép',
    `-- (tenant_id, ${table}_id) trỏ vào đây (docs/db/quy-uoc.md, mục "Mẫu đầu – dòng chứng từ").`,
    `-- alter table ${t} add constraint ${table}_tenant_id_uq unique (tenant_id, id);`,
    '',
    `create index ${table}_tenant_idx on ${t} (tenant_id);`,
  ];
  if (document) {
    lines.push(
      `-- Nếu định dạng số chứng từ không chứa năm thì thêm cột năm vào ràng buộc này.`,
      `create unique index ${table}_doc_no_uq on ${t} (tenant_id, doc_no) where doc_no is not null;`,
    );
  }
  lines.push(
    '',
    '-- Cách ly tenant bằng Row-Level Security (ADR 0004, ADR 0011). FORCE để chủ bảng (mep_owner) cũng chịu policy;',
    '-- biến phiên rỗng hoặc chưa đặt thì không thấy dòng nào. Biểu thức policy phải đúng nguyên văn (SchemaLintIT kiểm).',
    `alter table ${t} enable row level security;`,
    `alter table ${t} force row level security;`,
    `create policy ${table}_tenant_isolation on ${t}`,
    "    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)",
    "    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);",
  );
  if (document) {
    lines.push(
      '',
      '-- Không xóa cứng, không sửa khi đã ghi sổ, không lùi trạng thái đã duyệt (mục 12.2): hàm trigger dùng chung của plt',
      '-- (SQLSTATE MEP01, MEP02, MEP04). Trigger before chạy theo thứ tự tên: giữ _forbid_change_when_posted đứng trước',
      '-- _forbid_status_regression để dòng POSTED báo MEP02 trước.',
      `create trigger ${table}_forbid_delete before delete on ${t}`,
      '    for each row execute function plt.forbid_delete_unless_draft();',
      `create trigger ${table}_forbid_change_when_posted before update on ${t}`,
      '    for each row execute function plt.forbid_change_when_posted();',
      `create trigger ${table}_forbid_status_regression before update on ${t}`,
      '    for each row execute function plt.forbid_status_regression();',
      '',
      '-- Bảng dòng của chứng từ này (migration riêng): khóa ngoại ghép (tenant_id, <đầu>_id) rồi gắn trigger chặn sửa dòng',
      '-- khi đầu đã ghi sổ (MEP02); tham số là bảng đầu có schema và cột của bảng dòng trỏ về đầu:',
      `-- create trigger <bang_dong>_forbid_change_when_header_posted before insert or update or delete on ${schema}.<bang_dong>`,
      `--     for each row execute function plt.forbid_line_change_when_header_posted('${t}', '${table}_id');`,
    );
  }
  lines.push(
    '',
    `comment on table ${t} is '<mô tả tiếng Việt>';`,
    '-- comment on column … cho cột quan trọng; bảng chỉ thêm dòng thì thêm revoke update, delete ... from mep_app và trigger plt.append_only()',
    '-- (before update or delete for each row, và thêm một trigger before truncate for each statement vì truncate không đi qua trigger từng dòng).',
    '',
  );
  return lines.join('\n');
}

function fail(message) {
  process.stderr.write(`${message}\n`);
  process.exit(1);
}
