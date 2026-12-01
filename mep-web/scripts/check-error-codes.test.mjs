// Kiểm thử script `check-error-codes.mjs` (chạy bằng `node --test`, xem script `test:tools`).
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { after, describe, it } from 'node:test';
import { diffCodes, extractDocCodes, extractPolicyCodes } from './check-error-codes.mjs';

const webRoot = path.resolve(import.meta.dirname, '..');
const script = path.join(webRoot, 'scripts', 'check-error-codes.mjs');
const realDoc = path.resolve(webRoot, '..', 'docs', 'api', 'ma-loi.md');
const realPolicy = path.join(webRoot, 'src', 'app', 'core', 'errors', 'error-policy.ts');
const temps = [];

const tempDir = () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'mep-check-codes-test-'));
  temps.push(dir);
  return dir;
};
after(() => {
  for (const dir of temps) fs.rmSync(dir, { recursive: true, force: true });
});

const DOC = [
  '| Mã | HTTP |',
  '|---|---|',
  '| `MEP-API-VALIDATION` | 400 |',
  '| `MEP-API-CONFLICT` | 409 |',
  '| `MEP-PLT-SELF-APPROVAL` | 403 |',
  'Văn bản nhắc tới `MEP-API-KHONG-PHAI-DONG-BANG` ở giữa dòng.',
].join('\n');

const POLICY = [
  'export const ERROR_POLICY = {',
  "  'MEP-API-VALIDATION': 'field-errors',",
  "  'MEP-API-CONFLICT': 'conflict-reload',",
  "  'MEP-PLT-SELF-APPROVAL': 'self-approval',",
  "  'MEP-WEB-NETWORK': 'busy-retry',",
  '};',
].join('\n');

function run(doc, policy) {
  const dir = tempDir();
  const docPath = path.join(dir, 'ma-loi.md');
  const policyPath = path.join(dir, 'error-policy.ts');
  if (doc !== null) fs.writeFileSync(docPath, doc);
  if (policy !== null) fs.writeFileSync(policyPath, policy);
  return spawnSync(process.execPath, [script, '--doc', docPath, '--policy', policyPath], { encoding: 'utf8' });
}

describe('trích mã', () => {
  it('chỉ lấy ô đầu của dòng bảng, không lấy mã nhắc giữa văn bản', () => {
    assert.deepEqual(extractDocCodes(DOC), ['MEP-API-VALIDATION', 'MEP-API-CONFLICT', 'MEP-PLT-SELF-APPROVAL']);
  });

  it('lấy khóa nháy đơn ở đầu dòng của ERROR_POLICY', () => {
    assert.deepEqual(extractPolicyCodes(POLICY), [
      'MEP-API-VALIDATION',
      'MEP-API-CONFLICT',
      'MEP-PLT-SELF-APPROVAL',
      'MEP-WEB-NETWORK',
    ]);
  });
});

describe('diffCodes', () => {
  it('khớp thì không lệch; MEP-WEB-* được miễn ở cả hai chiều', () => {
    assert.deepEqual(diffCodes(['MEP-API-A', 'MEP-WEB-X'], ['MEP-API-A', 'MEP-WEB-Y']), { missing: [], extra: [] });
  });

  it('báo thiếu và thừa', () => {
    assert.deepEqual(diffCodes(['MEP-API-A', 'MEP-API-B'], ['MEP-API-B', 'MEP-API-C']), {
      missing: ['MEP-API-A'],
      extra: ['MEP-API-C'],
    });
  });
});

describe('check-error-codes (chạy script)', () => {
  it('khớp thì thoát 0', () => {
    const result = run(DOC, POLICY);
    assert.equal(result.status, 0, result.stderr);
  });

  it('thiếu mã ở bảng TS thì thoát 1 và nêu tên mã', () => {
    const result = run(DOC, POLICY.replace("  'MEP-API-CONFLICT': 'conflict-reload',\n", ''));
    assert.equal(result.status, 1);
    assert.match(result.stderr, /thiếu/);
    assert.match(result.stderr, /MEP-API-CONFLICT/);
  });

  it('mã thừa không có trong ma-loi.md thì thoát 1 và nêu tên mã', () => {
    const result = run(DOC, POLICY.replace('};', "  'MEP-SAL-MA-LA': 'show-detail',\n};"));
    assert.equal(result.status, 1);
    assert.match(result.stderr, /thừa/);
    assert.match(result.stderr, /MEP-SAL-MA-LA/);
  });

  it('mã MEP-WEB-* chỉ ở bảng TS được miễn', () => {
    const result = run(DOC, POLICY.replace('};', "  'MEP-WEB-UNEXPECTED': 'show-detail',\n};"));
    assert.equal(result.status, 0, result.stderr);
  });

  it('tệp không đọc được thì thoát 1 (đóng theo mặc định)', () => {
    assert.equal(run(null, POLICY).status, 1);
    assert.equal(run(DOC, null).status, 1);
  });

  it('không trích được mã nào từ một bên thì thoát 1, không coi là khớp', () => {
    assert.equal(run('không có bảng nào', POLICY).status, 1);
    assert.equal(run(DOC, 'export const ERROR_POLICY = {};').status, 1);
  });

  it('chạy qua đường dẫn khác realpath (symlink/tên tương đối) vẫn thực sự so sánh', () => {
    // Lệch phải thoát 1 dù script được gọi bằng đường dẫn tương đối, chứng tỏ `main` thật sự chạy.
    const dir = tempDir();
    fs.writeFileSync(path.join(dir, 'd.md'), DOC);
    fs.writeFileSync(path.join(dir, 'p.ts'), POLICY.replace("  'MEP-API-CONFLICT': 'conflict-reload',\n", ''));
    const result = spawnSync(
      process.execPath,
      [path.relative(webRoot, script), '--doc', path.join(dir, 'd.md'), '--policy', path.join(dir, 'p.ts')],
      {
        cwd: webRoot,
        encoding: 'utf8',
      },
    );
    assert.equal(result.status, 1);
  });

  it('bản thật: ma-loi.md và error-policy.ts của repo khớp nhau', () => {
    const result = spawnSync(process.execPath, [script, '--doc', realDoc, '--policy', realPolicy], {
      encoding: 'utf8',
    });
    assert.equal(result.status, 0, result.stderr);
  });
});
