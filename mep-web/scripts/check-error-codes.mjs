// Kiểm lệch mã lỗi: mọi mã `MEP-…` ở bảng của `docs/api/ma-loi.md` phải có khóa trong `ERROR_POLICY`
// (`src/app/core/errors/error-policy.ts`) và ngược lại. Mã `MEP-WEB-*` (chỉ của giao diện) được miễn ở cả hai chiều.
// Thoát 1 khi lệch, khi một bên không đọc được hoặc không trích được mã nào (đóng theo mặc định).
// Chạy bằng `npm run check:error-codes`.
//
// Dùng: node scripts/check-error-codes.mjs [--doc <ma-loi.md>] [--policy <error-policy.ts>]
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const webRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const defaultDoc = path.resolve(webRoot, '..', 'docs', 'api', 'ma-loi.md');
const defaultPolicy = path.join(webRoot, 'src', 'app', 'core', 'errors', 'error-policy.ts');

const CODE = String.raw`MEP-[A-Z0-9]+(?:-[A-Z0-9]+)+`;

/** Mã ở ô đầu của các dòng bảng dạng `` | `MEP-…` | … ``. */
export function extractDocCodes(markdown) {
  const pattern = new RegExp(String.raw`^\|\s*\x60(${CODE})\x60\s*\|`, 'gm');
  return [...markdown.matchAll(pattern)].map((match) => match[1]);
}

/** Khóa `'MEP-…':` ở đầu dòng của `ERROR_POLICY`. */
export function extractPolicyCodes(source) {
  const pattern = new RegExp(String.raw`^\s*'(${CODE})'\s*:`, 'gm');
  return [...source.matchAll(pattern)].map((match) => match[1]);
}

const isWebOnly = (code) => code.startsWith('MEP-WEB-');

/**
 * @returns {{ missing: string[], extra: string[] }} `missing`: có ở tài liệu mà thiếu ở bảng TS;
 *   `extra`: có ở bảng TS mà tài liệu không có. Đã sắp xếp, bỏ `MEP-WEB-*`.
 */
export function diffCodes(docCodes, policyCodes) {
  const doc = new Set(docCodes.filter((code) => !isWebOnly(code)));
  const policy = new Set(policyCodes.filter((code) => !isWebOnly(code)));
  return {
    missing: [...doc].filter((code) => !policy.has(code)).sort(),
    extra: [...policy].filter((code) => !doc.has(code)).sort(),
  };
}

function option(argv, name, fallback) {
  const index = argv.indexOf(name);
  return index >= 0 ? path.resolve(argv[index + 1] ?? '') : fallback;
}

function main(argv) {
  const docPath = option(argv, '--doc', defaultDoc);
  const policyPath = option(argv, '--policy', defaultPolicy);
  let docCodes;
  let policyCodes;
  try {
    docCodes = extractDocCodes(fs.readFileSync(docPath, 'utf8'));
    policyCodes = extractPolicyCodes(fs.readFileSync(policyPath, 'utf8'));
  } catch (error) {
    console.error(`check:error-codes: không đọc được tệp đầu vào (${error.message}).`);
    return 1;
  }
  if (docCodes.filter((code) => !isWebOnly(code)).length === 0) {
    console.error(`check:error-codes: không trích được mã lỗi nào từ ${docPath}; định dạng bảng đã đổi?`);
    return 1;
  }
  if (policyCodes.filter((code) => !isWebOnly(code)).length === 0) {
    console.error(`check:error-codes: không trích được khóa mã nào từ ${policyPath}; định dạng ERROR_POLICY đã đổi?`);
    return 1;
  }
  const { missing, extra } = diffCodes(docCodes, policyCodes);
  if (missing.length === 0 && extra.length === 0) {
    console.log(`check:error-codes: ERROR_POLICY khớp ${new Set(docCodes).size} mã của docs/api/ma-loi.md.`);
    return 0;
  }
  console.error('check:error-codes: ERROR_POLICY lệch docs/api/ma-loi.md:');
  if (missing.length > 0) {
    console.error(`  - thiếu ở error-policy.ts (có ở ma-loi.md): ${missing.join(', ')}`);
  }
  if (extra.length > 0) {
    console.error(`  - thừa ở error-policy.ts (không có ở ma-loi.md): ${extra.join(', ')}`);
  }
  console.error('Thêm hoặc bỏ dòng tương ứng ở ERROR_POLICY cùng lúc với bảng mã lỗi (mã MEP-WEB-* được miễn).');
  return 1;
}

// `import.meta.main` (Node 24.2+) đúng cả khi chạy qua symlink; so `argv[1]` với `import.meta.url` thì bỏ qua `main`
// im lặng (thoát 0 mà không so gì).
if (import.meta.main) {
  process.exitCode = main(process.argv.slice(2));
}
