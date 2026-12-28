// Kiểm thử script `check-api.mjs` (chạy bằng `node --test`, xem script `test:tools`).
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { after, describe, it } from 'node:test';
import { diffTrees, unknownUrls } from './check-api.mjs';

const webRoot = path.resolve(import.meta.dirname, '..');
const script = path.join(webRoot, 'scripts', 'check-api.mjs');
const generatedDir = path.join(webRoot, 'src', 'app', 'api', 'generated');
const temps = [];

const tempDir = () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'mep-check-api-test-'));
  temps.push(dir);
  return dir;
};
const write = (root, relative, content) => {
  const file = path.join(root, relative);
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file, content);
};
const runScript = (scriptPath, ...args) =>
  spawnSync(process.execPath, [scriptPath, ...args], { cwd: webRoot, encoding: 'utf8' });
const run = (...args) => runScript(script, ...args);

after(() => {
  for (const dir of temps) fs.rmSync(dir, { recursive: true, force: true });
});

describe('unknownUrls', () => {
  it('bắt địa chỉ viết tay không có trong hợp đồng; tên tham số khác nhau không sao', () => {
    const root = tempDir();
    write(root, 'features/a.ts', "get({ url: '/api/customers/{id}' }); get({ url: '/api/khach-hang' });");
    write(root, 'features/a.spec.ts', "get({ url: '/api/chi-co-trong-test' });");
    write(root, 'api/generated/types.gen.ts', "url: '/api/ban-sinh'");
    assert.deepEqual(unknownUrls(root, ['/api/customers/{customerId}']), [
      { file: 'features/a.ts', url: '/api/khach-hang' },
    ]);
  });
});

describe('diffTrees', () => {
  it('hai cây giống nhau thì không có khác biệt', () => {
    const a = tempDir();
    const b = tempDir();
    for (const root of [a, b]) {
      write(root, 'index.ts', 'export {};\n');
      write(root, 'sub/types.gen.ts', 'export type A = string;\n');
    }
    assert.deepEqual(diffTrees(a, b), []);
  });

  it('báo file thiếu, file thừa và file khác nội dung, kèm đường dẫn tương đối', () => {
    const expected = tempDir();
    const actual = tempDir();
    write(expected, 'index.ts', 'export {};\n');
    write(expected, 'types.gen.ts', 'export type A = string;\n');
    write(expected, 'only-expected.ts', '\n');
    write(actual, 'index.ts', 'export {};\n');
    write(actual, 'types.gen.ts', 'export type A = string; // sửa tay\n');
    write(actual, 'extra/only-actual.ts', '\n');
    const diffs = diffTrees(expected, actual);
    assert.deepEqual(diffs.map((d) => `${d.kind}:${d.file}`).sort(), [
      'extra:extra/only-actual.ts',
      'missing:only-expected.ts',
      'modified:types.gen.ts',
    ]);
  });
});

describe('check-api.mjs', () => {
  it('cây đã commit khớp bản sinh lại thì thoát 0', () => {
    const result = run();
    assert.equal(result.status, 0, result.stdout + result.stderr);
    // Phải thật sự so sánh: in dòng xác nhận (thoát 0 im lặng là dấu hiệu `main` không chạy).
    assert.match(result.stdout, /khớp bản sinh lại/);
  });

  it('sửa một byte ở bản sao thì thoát 1 và nêu tên file', () => {
    const copy = tempDir();
    fs.cpSync(generatedDir, copy, { recursive: true });
    const target = path.join(copy, 'types.gen.ts');
    fs.appendFileSync(target, ' ');
    const result = run('--committed', copy);
    assert.equal(result.status, 1, result.stdout + result.stderr);
    assert.match(result.stderr, /types\.gen\.ts/);
    assert.match(result.stderr, /npm run gen:api/);
  });

  it('thiếu file đã sinh ở bản sao thì thoát 1', () => {
    const copy = tempDir();
    fs.cpSync(generatedDir, copy, { recursive: true });
    fs.rmSync(path.join(copy, 'index.ts'));
    const result = run('--committed', copy);
    assert.equal(result.status, 1, result.stdout + result.stderr);
    assert.match(result.stderr, /index\.ts/);
  });

  // Chạy qua đường dẫn symlink/junction (thư mục checkout là symlink, workspace CI tự dựng...): argv[1] khác
  // realpath của module, không được làm `main` bị bỏ qua và thoát 0 mà không so gì (fail-open).
  describe('chạy qua đường dẫn symlink', () => {
    const linkedScript = () => {
      const link = path.join(tempDir(), 'scripts-link');
      try {
        fs.symlinkSync(path.join(webRoot, 'scripts'), link, 'junction');
      } catch (error) {
        return { skip: `không tạo được symlink/junction: ${error.code}` };
      }
      return { script: path.join(link, 'check-api.mjs') };
    };

    it('ca khớp vẫn so sánh và in dòng xác nhận', (t) => {
      const linked = linkedScript();
      if (linked.skip) return t.skip(linked.skip);
      const result = runScript(linked.script);
      assert.equal(result.status, 0, result.stdout + result.stderr);
      assert.match(result.stdout, /khớp bản sinh lại/);
    });

    it('ca lệch vẫn thoát 1', (t) => {
      const linked = linkedScript();
      if (linked.skip) return t.skip(linked.skip);
      const copy = tempDir();
      fs.cpSync(generatedDir, copy, { recursive: true });
      fs.appendFileSync(path.join(copy, 'types.gen.ts'), ' ');
      const result = runScript(linked.script, '--committed', copy);
      assert.equal(result.status, 1, result.stdout + result.stderr);
      assert.match(result.stderr, /types.gen.ts/);
    });
  });
});
