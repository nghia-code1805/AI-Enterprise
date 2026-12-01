// Kiểm lệch hợp đồng API: sinh lại client từ `docs/api/openapi.json` vào thư mục tạm rồi so từng byte với
// `src/app/api/generated`. Thoát 1 khi có file thiếu, thừa hoặc khác. Chạy bằng `npm run check:api`.
//
// Dùng: node scripts/check-api.mjs [--committed <thư-mục>]   (mặc định src/app/api/generated)
import { spawnSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const webRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const defaultCommitted = path.join(webRoot, 'src', 'app', 'api', 'generated');
const generatorBin = path.join(webRoot, 'node_modules', '@hey-api', 'openapi-ts', 'bin', 'run.js');

/** Danh sách file (đường dẫn tương đối, dấu `/`) dưới `root`, đã sắp xếp; thư mục không tồn tại thì rỗng. */
function listFiles(root) {
  if (!fs.existsSync(root)) return [];
  return fs
    .readdirSync(root, { recursive: true, withFileTypes: true })
    .filter((entry) => entry.isFile())
    .map((entry) => path.relative(root, path.join(entry.parentPath, entry.name)).split(path.sep).join('/'))
    .sort();
}

/**
 * So cây `actual` (đã commit) với cây `expected` (vừa sinh).
 * @returns {{ kind: 'missing' | 'extra' | 'modified', file: string }[]} `missing`: có ở bản sinh mà thiếu ở bản
 *   commit; `extra`: thừa ở bản commit; `modified`: nội dung khác.
 */
export function diffTrees(expected, actual) {
  const expectedFiles = new Set(listFiles(expected));
  const actualFiles = new Set(listFiles(actual));
  const diffs = [];
  for (const file of expectedFiles) {
    if (!actualFiles.has(file)) diffs.push({ kind: 'missing', file });
    else if (!fs.readFileSync(path.join(expected, file)).equals(fs.readFileSync(path.join(actual, file)))) {
      diffs.push({ kind: 'modified', file });
    }
  }
  for (const file of actualFiles) {
    if (!expectedFiles.has(file)) diffs.push({ kind: 'extra', file });
  }
  return diffs;
}

const MESSAGES = {
  missing: 'thiếu (có ở bản sinh lại)',
  extra: 'thừa (không có ở bản sinh lại)',
  modified: 'khác nội dung bản sinh lại',
};

function main(argv) {
  const flag = argv.indexOf('--committed');
  const committed = flag >= 0 ? path.resolve(argv[flag + 1] ?? '') : defaultCommitted;

  const out = fs.mkdtempSync(path.join(os.tmpdir(), 'mep-check-api-'));
  try {
    const run = spawnSync(process.execPath, [generatorBin, '-f', 'openapi-ts.config.ts', '-o', out], {
      cwd: webRoot,
      encoding: 'utf8',
    });
    if (run.status !== 0) {
      console.error(`Không sinh lại được client để so sánh (mã thoát ${run.status}):\n${run.stdout}${run.stderr}`);
      return 1;
    }
    const diffs = diffTrees(out, committed);
    if (diffs.length === 0) {
      console.log(`check:api: ${path.relative(webRoot, committed) || '.'} khớp bản sinh lại từ docs/api/openapi.json.`);
      return 0;
    }
    console.error('check:api: client API lệch hợp đồng docs/api/openapi.json:');
    for (const { kind, file } of diffs) console.error(`  - ${file}: ${MESSAGES[kind]}`);
    console.error(
      'Chạy `npm run gen:api` trong mep-web và commit cùng `docs/api/openapi.json`. Không sửa tay thư mục generated.',
    );
    return 1;
  } finally {
    fs.rmSync(out, { recursive: true, force: true });
  }
}

// `import.meta.main` (Node 24.2+) đúng cả khi chạy qua symlink; so `argv[1]` với `import.meta.url` thì bỏ qua `main`
// im lặng khi hai đường dẫn khác realpath (thoát 0 mà không so gì).
if (import.meta.main) {
  process.exitCode = main(process.argv.slice(2));
}
