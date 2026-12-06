// Kiểm bản build production (`dist/mep-web/browser`): không được chứa
//  - dấu của trang showcase (`data-mep-showcase`, `dev/showcase`): showcase chỉ có ở bản dev (`fileReplacements`);
//  - file `config.local.json`: nó chứa khóa PrimeUI của máy dev (không bao giờ được phát hành).
// Thoát 1 khi vi phạm, khi thư mục không có `index.html` (build chưa chạy hay sai đường dẫn: đóng theo mặc định).
// Chỉ in tên file và loại vi phạm, **không bao giờ in nội dung file** (nội dung `config.local.json` là khóa bí mật).
// Chạy bằng `npm run check:dist` sau `npm run build`.
//
// Dùng: node scripts/check-dist.mjs [--dist <thư-mục>]   (mặc định dist/mep-web/browser)
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const webRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const defaultDist = path.join(webRoot, 'dist', 'mep-web', 'browser');

const FORBIDDEN_FILES = ['config.local.json'];
const FORBIDDEN_MARKERS = ['data-mep-showcase', 'dev/showcase'];

/** Mọi file dưới `root` (đường dẫn tương đối, dấu `/`). */
function listFiles(root) {
  return fs
    .readdirSync(root, { recursive: true, withFileTypes: true })
    .filter((entry) => entry.isFile())
    .map((entry) => path.relative(root, path.join(entry.parentPath, entry.name)).split(path.sep).join('/'))
    .sort();
}

/**
 * @returns {string[]} danh sách vi phạm (đã gồm tên file); rỗng là sạch.
 */
export function findViolations(dist) {
  const violations = [];
  for (const file of listFiles(dist)) {
    if (FORBIDDEN_FILES.includes(path.posix.basename(file))) {
      violations.push(`${file}: file cấu hình cục bộ của máy dev (khóa PrimeUI) không được có trong bản phát hành`);
      continue;
    }
    const content = fs.readFileSync(path.join(dist, file), 'latin1');
    for (const marker of FORBIDDEN_MARKERS) {
      if (content.includes(marker)) {
        violations.push(`${file}: chứa "${marker}" (showcase lọt vào bản production)`);
      }
    }
  }
  return violations;
}

function main(argv) {
  const index = argv.indexOf('--dist');
  const dist = index >= 0 ? path.resolve(argv[index + 1] ?? '') : defaultDist;
  if (!fs.existsSync(path.join(dist, 'index.html'))) {
    console.error(`check:dist: không thấy ${path.join(dist, 'index.html')}; chạy "npm run build" trước.`);
    return 1;
  }
  const violations = findViolations(dist);
  if (violations.length === 0) {
    console.log('check:dist: bản production sạch (không showcase, không config.local.json).');
    return 0;
  }
  console.error('check:dist: bản production vi phạm:');
  for (const violation of violations) {
    console.error(`  - ${violation}`);
  }
  console.error(
    'Cách sửa: kiểm fileReplacements của dev-routes ở angular.json (cấu hình production) và assets.ignore của config.local.json.',
  );
  return 1;
}

if (import.meta.main) {
  process.exit(main(process.argv.slice(2)));
}
