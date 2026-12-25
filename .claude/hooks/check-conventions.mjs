#!/usr/bin/env node
/**
 * Hook PostToolUse (Edit|Write): soát nhanh quy ước MEP trên file vừa ghi.
 *
 * - Vi phạm chắc chắn (ranh giới module, tên/vị trí migration, đối tượng SQL không ghi schema,
 *   khóa ngoại chéo schema, kiểu số thực trong SQL…) → `decision: "block"`: Claude nhận lý do và sửa ngay.
 * - Dấu hiệu đáng ngờ (double/float trong Java, số pháp lý viết cứng, thiếu @Profile, bảng thiếu
 *   tenant_id/RLS…) → `additionalContext`: Claude tự xét, bỏ qua nếu là dương tính giả.
 *
 * Đây là lưới an toàn rẻ chạy sau mỗi lần ghi, chỉ để báo sớm; nguồn sự thật là ModularityTests,
 * ArchitectureRulesTest (quy tắc trong MepArchitectureRules: tiền, Clock, profile, tenant, null),
 * SchemaMigrationIT, SchemaLintIT (quy ước bảng: RLS đủ bộ, policy chuẩn, kiểu cột…; docs/db/quy-uoc.md)
 * và review (agent mep-rule-reviewer). Không gọi tiến trình con, chỉ đọc file.
 */
import { existsSync, mkdirSync, readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, relative, resolve, sep } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..');
const MIGRATION_DIR = 'mep-core/src/main/resources/db/migration';

/** Module của lõi → schema PostgreSQL (CLAUDE.md, bảng module). */
const SCHEMA_OF = {
  platform: 'plt', masterdata: 'md', sales: 'sal', purchasing: 'pur', inventory: 'inv',
  manufacturing: 'mfg', quality: 'qms', hr: 'hr', accounting: 'acc', finance: 'fin', reporting: 'bi', maintenance: 'mnt',
};
const SCHEMAS = Object.values(SCHEMA_OF);
/** Module mà accounting phụ thuộc `events` → không được phụ thuộc ngược accounting (vòng phụ thuộc). */
const EVENT_SOURCES = ['sales', 'purchasing', 'inventory', 'manufacturing', 'hr', 'finance'];

const blocks = [];
const warns = [];

main();

function main() {
  let input;
  try {
    input = JSON.parse(readFileSync(0, 'utf8') || '{}');
  } catch {
    return;
  }
  const filePath = input.tool_input?.file_path ?? input.tool_response?.filePath;
  if (!filePath) return;
  const abs = resolve(input.cwd ?? ROOT, filePath);
  const rel = relative(ROOT, abs).split(sep).join('/');
  if (rel.startsWith('..') || !existsSync(abs)) return;
  const src = readFileSync(abs, 'utf8');

  if (rel.endsWith('.java') && /^mep-(core|integration|contracts)\/src\/main\/java\//.test(rel)) {
    checkJava(rel, src);
  } else if (rel.startsWith(`${MIGRATION_DIR}/`)) {
    checkMigration(rel, src);
  } else if (/^docs\/spec\/[^/]+\.md$/.test(rel)) {
    remindOnce(input.session_id, 'spec-docx',
      `Vừa sửa ${rel}. File docx ở thư mục gốc là bản gốc của đặc tả: sửa cả docx cho khớp (skill mep-spec-sync).`);
  }
  emit();
}

// ---------------------------------------------------------------------------------------------
// Java
// ---------------------------------------------------------------------------------------------

function checkJava(rel, src) {
  const { code, noComments, literals } = scanJava(src);
  const lineOf = (index) => src.slice(0, index).split('\n').length;
  const linesMatching = (re, text = code) => [...new Set([...text.matchAll(re)].map((m) => lineOf(m.index)))];
  const module = /^mep-core\/src\/main\/java\/vn\/mep\/([a-z]+)\//.exec(rel)?.[1];

  // 1. Ranh giới module (CLAUDE.md, "Quy tắc module").
  if (module) {
    for (const m of noComments.matchAll(/\bvn\.mep\.([a-z]+)\.([A-Za-z0-9_.]+)/g)) {
      const target = m[1];
      if (target === module || target === 'contracts' || !(target in SCHEMA_OF)) continue;
      const at = `${rel}:${lineOf(m.index)}`;
      if (m[2].startsWith('internal')) {
        blocks.push(`${at}: module ${module} dùng gói \`vn.mep.${target}.internal\` — chỉ được dùng ${apiName(target)} (gói gốc) và gói events của module khác.`);
      } else if (target === 'accounting' && EVENT_SOURCES.includes(module)) {
        blocks.push(`${at}: module ${module} phụ thuộc accounting → vòng phụ thuộc (accounting đã phụ thuộc \`${module} :: events\`). Dùng đảo phụ thuộc và ghi ADR (skill mep-module-boundary).`);
      } else if (module === 'platform') {
        blocks.push(`${at}: platform là tầng dưới cùng, không được phụ thuộc module nào (đang dùng vn.mep.${target}).`);
      } else if (module === 'masterdata' && target !== 'platform') {
        blocks.push(`${at}: masterdata chỉ được phụ thuộc platform (đang dùng vn.mep.${target}).`);
      }
    }
  }
  if (rel.startsWith('mep-integration/')) {
    for (const m of noComments.matchAll(/\bvn\.mep\.([a-z]+)\./g)) {
      if (m[1] in SCHEMA_OF) {
        blocks.push(`${rel}:${lineOf(m.index)}: integration-gateway không được phụ thuộc mã của lõi (vn.mep.${m[1]}); chỉ dùng mep-contracts và gọi REST của lõi.`);
      }
    }
  }
  if (rel.startsWith('mep-contracts/')) {
    const spring = linesMatching(/\borg\.springframework\./g, noComments);
    if (spring.length) blocks.push(`${rel} dòng ${spring.join(', ')}: mep-contracts là Java thuần, không phụ thuộc Spring.`);
  }

  // 2. Tiền và số lượng.
  const floating = linesMatching(/\b(?:double|float|Double|Float)\b|\.(?:doubleValue|floatValue)\s*\(/g);
  if (floating.length) {
    warns.push(`${rel} dòng ${floating.join(', ')}: dùng double/float — tiền và số lượng phải là BigDecimal (VND scale 0; đơn giá, số lượng scale 4). Bỏ qua nếu không phải tiền/số lượng.`);
  }
  const bdFromDouble = linesMatching(/new\s+BigDecimal\s*\(\s*-?\d+\.\d/g);
  if (bdFromDouble.length) {
    warns.push(`${rel} dòng ${bdFromDouble.join(', ')}: new BigDecimal(<số thực>) mang sai số nhị phân — dùng new BigDecimal("…") hoặc BigDecimal.valueOf(…).`);
  }
  const unsafeDivide = [];
  for (const m of code.matchAll(/\.divide\s*\(/g)) {
    const args = balancedArgs(code, m.index + m[0].length - 1);
    if (args !== null && args.trim() && topLevelCommas(args) === 0) unsafeDivide.push(lineOf(m.index));
  }
  if (unsafeDivide.length) {
    warns.push(`${rel} dòng ${unsafeDivide.join(', ')}: divide(x) một đối số ném ArithmeticException khi chia không hết — dùng Amounts.divide/vnd/lineAmount (HALF_UP, ADR 0015); setScale/divide có RoundingMode hay MathContext ngoài Amounts bị ROUNDING_ONLY_IN_AMOUNTS chặn trong build.`);
  }

  // 3. Tham số pháp lý viết cứng (ADR 0006).
  const legal = linesMatching(
    /(?<![\w.])(?:0\.105|0\.215|10\.5|21\.5|15_?500_?000|6_?200_?000|5_?310_?000|4_?730_?000|4_?140_?000|3_?700_?000)(?![\w.])/g,
    noComments);
  if (legal.length) {
    warns.push(`${rel} dòng ${legal.join(', ')}: trông giống tham số pháp lý viết cứng (tỷ lệ bảo hiểm, giảm trừ gia cảnh, lương tối thiểu vùng…) — phải đọc từ plt.legal_param theo ngày chứng từ (ADR 0006).`);
  }

  // 4. Tài khoản TT99 đã bỏ.
  const removedAccounts = linesMatching(/"(?:611|631)\d*"/g, noComments);
  if (removedAccounts.length) {
    warns.push(`${rel} dòng ${removedAccounts.join(', ')}: TK 611/631 đã bị Thông tư 99 bỏ; MEP chỉ kê khai thường xuyên.`);
  }

  // 5. Vai trò tiến trình (profile api | worker).
  if (/@(?:Rest)?Controller\b/.test(code) && !/@Profile\s*\(\s*(?:value\s*=\s*)?\{?\s*"api"/.test(noComments)) {
    warns.push(`${rel}: controller chưa gắn @Profile("api") — REST chỉ chạy ở core-api (bỏ qua nếu dùng annotation gộp đã có @Profile("api")).`);
  }
  if (/@Scheduled\b/.test(code) && !/@Profile\s*\(\s*(?:value\s*=\s*)?\{?\s*"worker"/.test(noComments)) {
    warns.push(`${rel}: có @Scheduled nhưng chưa gắn @Profile("worker") — job và poller outbox chỉ chạy ở core-worker.`);
  }

  // 6. tenant_id phải lấy từ JWT, không nhận từ request (ADR 0004).
  const tenantFromRequest = linesMatching(
    /@(?:RequestParam|PathVariable|RequestHeader)\b(?:\s*\([^)]*\))?\s+(?:final\s+)?[\w.<>]+\s+tenant\w*|@(?:RequestParam|PathVariable|RequestHeader)\s*\(\s*(?:(?:name|value)\s*=\s*)?"tenant/gi,
    noComments);
  if (tenantFromRequest.length) {
    warns.push(`${rel} dòng ${tenantFromRequest.join(', ')}: tenant nhận từ request — tenant phải lấy từ claim trong JWT (security context), không tin dữ liệu client gửi lên (ADR 0004).`);
  }

  // 7. SQL viết tay truy cập schema của module khác (không join chéo schema).
  if (module && module !== 'reporting') {
    const own = SCHEMA_OF[module];
    const cross = new Set();
    for (const lit of literals) {
      if (!/\b(?:select|insert|update|delete|from|join)\b/i.test(lit.text)) continue;
      for (const m of lit.text.matchAll(/\b(plt|md|sal|pur|inv|mfg|qms|hr|acc|fin|bi|mnt)\.([a-z_][a-z0-9_]*)\b(?!\s*\()/gi)) {
        if (m[1].toLowerCase() !== own) cross.add(`${lineOf(lit.index)} (${m[0]})`);
      }
    }
    if (cross.size) {
      warns.push(`${rel} dòng ${[...cross].join(', ')}: SQL của module ${module} chạm schema module khác — mỗi module chỉ đọc/ghi schema ${own}; dữ liệu module khác đọc qua API của nó.`);
    }
  }
}

/** Trả về bản sao cùng độ dài: `code` (bỏ comment + nội dung chuỗi), `noComments` (giữ chuỗi), và danh sách chuỗi. */
function scanJava(src) {
  const code = src.split('');
  const noComments = src.split('');
  const literals = [];
  const blank = (arr, a, b) => {
    for (let k = a; k < b; k++) if (src[k] !== '\n') arr[k] = ' ';
  };
  const n = src.length;
  let i = 0;
  while (i < n) {
    if (src.startsWith('//', i)) {
      const e = indexOrEnd(src, '\n', i);
      blank(code, i, e);
      blank(noComments, i, e);
      i = e;
    } else if (src.startsWith('/*', i)) {
      const e = indexOrEnd(src, '*/', i + 2, 2);
      blank(code, i, e);
      blank(noComments, i, e);
      i = e;
    } else if (src.startsWith('"""', i)) {
      const e = indexOrEnd(src, '"""', i + 3, 3);
      literals.push({ index: i, text: src.slice(i + 3, Math.max(i + 3, e - 3)) });
      blank(code, i + 3, e - 3);
      i = e;
    } else if (src[i] === '"' || src[i] === "'") {
      const quote = src[i];
      let j = i + 1;
      while (j < n && src[j] !== quote && src[j] !== '\n') j += src[j] === '\\' ? 2 : 1;
      if (quote === '"') literals.push({ index: i, text: src.slice(i + 1, j) });
      blank(code, i + 1, j);
      i = Math.min(j + 1, n);
    } else {
      i++;
    }
  }
  return { code: code.join(''), noComments: noComments.join(''), literals };
}

function balancedArgs(text, openIndex) {
  let depth = 0;
  for (let k = openIndex; k < text.length; k++) {
    if (text[k] === '(') depth++;
    else if (text[k] === ')' && --depth === 0) return text.slice(openIndex + 1, k);
  }
  return null;
}

function topLevelCommas(args) {
  let depth = 0;
  let count = 0;
  for (const ch of args) {
    if ('(<['.includes(ch)) depth++;
    else if (')>]'.includes(ch)) depth--;
    else if (ch === ',' && depth === 0) count++;
  }
  return count;
}

// ---------------------------------------------------------------------------------------------
// Migration Flyway (ADR 0005)
// ---------------------------------------------------------------------------------------------

function checkMigration(rel, src) {
  const [, folder, file] = /^[^]*\/db\/migration\/([^/]+)\/(.+)$/.exec(rel) ?? [];
  if (!folder || !file) return;
  if (!SCHEMAS.includes(folder)) {
    blocks.push(`${rel}: "${folder}" không phải thư mục schema của module nào (${SCHEMAS.join(', ')}).`);
    return;
  }
  if (!file.endsWith('.sql')) return;

  const name = /^V(\d{12})__([a-z]+)_([a-z0-9_]+)\.sql$/.exec(file);
  if (!name) {
    blocks.push(`${rel}: tên migration phải là V<yyyyMMddHHmm>__${folder}_<mo_ta_snake_case>.sql (ADR 0005). Tạo đúng tên bằng: node .claude/skills/mep-migration/scripts/new-migration.mjs ${folder} <mo_ta>`);
  } else {
    if (name[2] !== folder) blocks.push(`${rel}: tiền tố schema trong tên ("${name[2]}") khác thư mục ("${folder}").`);
    const duplicates = filesWithVersion(name[1]).filter((p) => p !== rel);
    if (duplicates.length) {
      blocks.push(`${rel}: trùng phiên bản V${name[1]} với ${duplicates.join(', ')} — mọi thư mục dùng chung một dãy phiên bản Flyway.`);
    }
  }

  const { clean, statements } = scanSql(src);
  const lineOf = (index) => src.slice(0, index).split('\n').length;

  // Mọi đối tượng phải ghi rõ schema, và chỉ là schema của chính thư mục này.
  // `truncate` chỉ tính là câu lệnh khi đứng đầu câu (lookbehind): trigger `before truncate on plt.x … for each statement`
  // của bảng chỉ thêm và `grant/revoke … truncate on …` không phải câu lệnh truncate.
  const targets = [
    /\b(create\s+(?:unlogged\s+)?table(?:\s+if\s+not\s+exists)?|alter\s+table(?:\s+if\s+exists)?(?:\s+only)?|drop\s+table(?:\s+if\s+exists)?|create\s+(?:or\s+replace\s+)?(?:materialized\s+)?view(?:\s+if\s+not\s+exists)?|create\s+sequence(?:\s+if\s+not\s+exists)?|create\s+type|create\s+(?:or\s+replace\s+)?(?:function|procedure)|insert\s+into|delete\s+from|(?<=(?:^|;)\s*)truncate(?:\s+table)?|references|comment\s+on\s+(?:table|column|view|function))\s+("?[\w$]+"?(?:\."?[\w$]+"?)*)/gi,
    /\b(create\s+(?:unique\s+)?index(?:\s+concurrently)?(?:\s+if\s+not\s+exists)?\s+"?\w+"?\s+on(?:\s+only)?)\s+("?[\w$]+"?(?:\."?[\w$]+"?)*)/gi,
    /\b(create\s+policy\s+"?\w+"?\s+on)\s+("?[\w$]+"?(?:\."?[\w$]+"?)*)/gi,
    /\b(create\s+(?:or\s+replace\s+)?(?:constraint\s+)?trigger\s+"?\w+"?[^;]*?\bon)\s+("?[\w$]+"?(?:\."?[\w$]+"?)*)/gi,
    /\b(update(?:\s+only)?)\s+("?[\w$]+"?(?:\."?[\w$]+"?)*)\s+set\b/gi,
  ];
  const unqualified = [];
  for (const re of targets) {
    for (const m of clean.matchAll(re)) {
      const objectName = m[2].replaceAll('"', '');
      const schema = objectName.includes('.') ? objectName.split('.')[0].toLowerCase() : null;
      const keyword = m[1].replace(/\s+/g, ' ').split(' ').slice(0, 2).join(' ').toLowerCase();
      if (!schema || !SCHEMAS.includes(schema)) {
        unqualified.push(`dòng ${lineOf(m.index)} (${keyword} ${objectName})`);
      } else if (schema !== folder) {
        const what = keyword === 'references' ? 'khóa ngoại chéo schema' : 'tác động schema khác';
        blocks.push(`${rel}:${lineOf(m.index)}: ${what} (${objectName}) — migration trong thư mục ${folder} chỉ được chạm schema ${folder}; tham chiếu module khác chỉ lưu id, không khóa ngoại.`);
      }
    }
  }
  if (unqualified.length) {
    blocks.push(`${rel}: đối tượng chưa ghi rõ schema ở ${unqualified.join(', ')} — luôn viết ${folder}.<tên>, không dựa vào search_path.`);
  }

  // Kiểu số thực cho dữ liệu số.
  const floatTypes = [...clean.matchAll(/\b(double\s+precision|real|float[48]?)\b/gi)].map((m) => lineOf(m.index));
  if (floatTypes.length) {
    blocks.push(`${rel} dòng ${floatTypes.join(', ')}: kiểu số thực — tiền dùng numeric(19,0), đơn giá/số lượng numeric(19,4).`);
  }
  const moneyType = [...clean.matchAll(/\bmoney\b/gi)].map((m) => lineOf(m.index));
  if (moneyType.length) warns.push(`${rel} dòng ${moneyType.join(', ')}: kiểu money phụ thuộc locale — dùng numeric.`);

  // Bảng nghiệp vụ: tenant_id + RLS (ADR 0004). Bảng dùng chung mọi tenant: ghi `-- global: <lý do>` ngay trên create table.
  for (const st of statements) {
    const created = /^\s*create\s+(?:unlogged\s+)?table(?:\s+if\s+not\s+exists)?\s+("?[\w$]+"?\.)?"?([\w$]+)"?/i.exec(st.clean);
    if (!created) continue;
    const table = `${folder}.${created[2]}`;
    if (/--\s*global\s*:/i.test(st.raw)) continue;
    if (!/\btenant_id\b/i.test(st.clean)) {
      warns.push(`${rel}:${lineOf(st.start + created.index + created[0].search(/create/i))}: bảng ${table} không có tenant_id. Bảng nghiệp vụ bắt buộc có tenant_id; nếu là bảng dùng chung mọi tenant thì thêm dòng \`-- global: <lý do>\` ngay trên create table.`);
    } else {
      const alterRls = (what) => new RegExp(`alter\\s+table\\s+(?:only\\s+)?"?${folder}"?\\."?${created[2]}"?\\s+${what}\\s+row\\s+level\\s+security`, 'i').test(clean);
      if (!alterRls('enable')) {
        warns.push(`${rel}: bảng ${table} có tenant_id nhưng chưa bật Row-Level Security và policy cách ly tenant trong cùng migration (ADR 0004).`);
      } else {
        if (!alterRls('force')) {
          warns.push(`${rel}: bảng ${table} có tenant_id nhưng thiếu \`alter table ${table} force row level security\` — không có FORCE thì chủ bảng (mep_owner, chạy Flyway) bỏ qua policy (ADR 0011). SchemaLintIT sẽ báo RLS_NOT_FORCED.`);
        }
        const policies = statements.filter((p) => new RegExp(`^\\s*create\\s+policy\\s+"?\\w+"?\\s+on\\s+(?:only\\s+)?"?${folder}"?\\."?${created[2]}"?(?![\\w$])`, 'i').test(p.clean));
        if (policies.some((p) => !/\bnullif\s*\(/i.test(p.clean))) {
          warns.push(`${rel}: policy của bảng ${table} thiếu \`nullif(…)\` — biểu thức chuẩn là tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid; thiếu nullif thì biến phiên rỗng gây lỗi ép kiểu thay vì thấy 0 dòng (ADR 0011). SchemaLintIT sẽ báo TENANT_POLICY_MISSING hoặc TENANT_POLICY_WEAKENED.`);
        }
      }
    }
  }

  // Thay đổi phá vỡ: làm hai bước.
  const breaking = [...clean.matchAll(/\b(drop\s+column|drop\s+table|rename\s+column|rename\s+to|alter\s+column\s+"?\w+"?\s+(?:set\s+data\s+)?type)\b/gi)]
    .map((m) => `dòng ${lineOf(m.index)} (${m[1].replace(/\s+/g, ' ').toLowerCase()})`);
  if (breaking.length) {
    warns.push(`${rel}: thay đổi phá vỡ ở ${breaking.join(', ')} — đổi cấu trúc theo hai bước (thêm trước, xóa ở lần phát hành sau) để rolling deploy 2 bản core-api không lỗi.`);
  }
  // `set search_path = pg_catalog, pg_temp` là mệnh đề bắt buộc của hàm SECURITY DEFINER (ADR 0016), không phải đổi search_path của migration.
  if (/\bset\s+(?:local\s+)?search_path\b(?!\s*(?:=|to)\s*pg_catalog\s*,\s*pg_temp\b)/i.test(clean)) {
    warns.push(`${rel}: có set search_path — migration phải ghi rõ schema, không dựa vào search_path.`);
  }
  if (folder === 'acc' && /(?:\bdelete\s+from|(?<=(?:^|;)\s*)truncate)\b/i.test(clean)) {
    warns.push(`${rel}: xóa dữ liệu trong schema acc — dữ liệu kế toán không xóa cứng (mục 12), chỉ lập chứng từ đảo.`);
  }
  if (/'(?:611|631)\d*'/.test(src)) {
    warns.push(`${rel}: có tài khoản 611/631 — Thông tư 99 đã bỏ hai tài khoản này.`);
  }
}

/** Tách câu lệnh SQL; `clean` cùng độ dài, bỏ comment và nội dung chuỗi '…'; giữ nguyên thân $$…$$. */
function scanSql(src) {
  const clean = src.split('');
  const blank = (a, b) => {
    for (let k = a; k < b; k++) if (src[k] !== '\n') clean[k] = ' ';
  };
  const bounds = [];
  const n = src.length;
  let start = 0;
  let i = 0;
  while (i < n) {
    if (src.startsWith('--', i)) {
      const e = indexOrEnd(src, '\n', i);
      blank(i, e);
      i = e;
    } else if (src.startsWith('/*', i)) {
      const e = indexOrEnd(src, '*/', i + 2, 2);
      blank(i, e);
      i = e;
    } else if (src[i] === "'") {
      let j = i + 1;
      while (j < n) {
        if (src[j] === "'" && src[j + 1] === "'") j += 2;
        else if (src[j] === "'") break;
        else j++;
      }
      blank(i + 1, j);
      i = j + 1;
    } else if (src[i] === '$') {
      const tag = /^\$[A-Za-z_]*\$/.exec(src.slice(i, i + 64))?.[0];
      i = tag ? indexOrEnd(src, tag, i + tag.length, tag.length) : i + 1;
    } else if (src[i] === ';') {
      bounds.push([start, i + 1]);
      start = ++i;
    } else {
      i++;
    }
  }
  if (src.slice(start).trim()) bounds.push([start, n]);
  const cleanText = clean.join('');
  return {
    clean: cleanText,
    statements: bounds.map(([s, e]) => ({ start: s, raw: src.slice(s, e), clean: cleanText.slice(s, e) })),
  };
}

function filesWithVersion(version) {
  const base = join(ROOT, ...MIGRATION_DIR.split('/'));
  if (!existsSync(base)) return [];
  const found = [];
  for (const dir of readdirSync(base, { withFileTypes: true })) {
    if (!dir.isDirectory()) continue;
    for (const f of readdirSync(join(base, dir.name))) {
      if (f.startsWith(`V${version}__`)) found.push(`${MIGRATION_DIR}/${dir.name}/${f}`);
    }
  }
  return found;
}

// ---------------------------------------------------------------------------------------------
// Tiện ích
// ---------------------------------------------------------------------------------------------

function indexOrEnd(text, token, from, add = 0) {
  const k = text.indexOf(token, from);
  return k < 0 ? text.length : k + add;
}

function apiName(module) {
  return module === 'masterdata' ? 'MasterDataApi' : `${module.charAt(0).toUpperCase()}${module.slice(1)}Api`;
}

/** Nhắc một lần mỗi phiên (đánh dấu bằng file tạm). */
function remindOnce(sessionId, key, message) {
  const dir = join(tmpdir(), 'mep-claude-hooks');
  const marker = join(dir, `${String(sessionId ?? 'no-session').replace(/[^\w-]/g, '_')}-${key}`);
  try {
    if (existsSync(marker)) return;
    mkdirSync(dir, { recursive: true });
    writeFileSync(marker, '');
  } catch {
    /* không ghi được dấu thì vẫn nhắc */
  }
  warns.push(message);
}

function emit() {
  if (blocks.length) {
    const reason = [
      'Hook MEP: file vừa ghi vi phạm quy tắc bắt buộc (CLAUDE.md / ADR) — sửa ngay:',
      ...blocks.map((b) => `• ${b}`),
      ...(warns.length ? ['Cần tự kiểm tra thêm:', ...warns.map((w) => `• ${w}`)] : []),
    ].join('\n');
    process.stdout.write(JSON.stringify({ decision: 'block', reason }));
  } else if (warns.length) {
    const additionalContext = [
      'Hook MEP: dấu hiệu cần tự kiểm tra (bỏ qua nếu là dương tính giả):',
      ...warns.map((w) => `• ${w}`),
    ].join('\n');
    process.stdout.write(JSON.stringify({ hookSpecificOutput: { hookEventName: 'PostToolUse', additionalContext } }));
  }
}
