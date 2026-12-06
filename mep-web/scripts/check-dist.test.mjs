// Kiểm thử script `check-dist.mjs` (chạy bằng `node --test`, xem script `test:tools`).
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { after, describe, it } from 'node:test';

const script = path.resolve(import.meta.dirname, 'check-dist.mjs');
const temps = [];
after(() => {
  for (const dir of temps) fs.rmSync(dir, { recursive: true, force: true });
});

/** Dựng một `dist` giả từ bảng `{ đường dẫn: nội dung }`; luôn có index.html trừ khi bảng đã có. */
function fakeDist(files) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'mep-check-dist-test-'));
  temps.push(dir);
  const all = { 'index.html': '<mep-root></mep-root>', 'main-ABC.js': 'console.log(1)', ...files };
  for (const [name, content] of Object.entries(all)) {
    const target = path.join(dir, name);
    fs.mkdirSync(path.dirname(target), { recursive: true });
    fs.writeFileSync(target, content);
  }
  return dir;
}

const run = (dist) => spawnSync(process.execPath, [script, '--dist', dist], { encoding: 'utf8' });
const output = (result) => `${result.stdout}${result.stderr}`;

describe('check-dist', () => {
  it('dist sạch: thoát 0', () => {
    assert.equal(run(fakeDist({})).status, 0);
  });

  it('dist có data-mep-showcase trong JS: thoát 1 và nêu tên file', () => {
    const result = run(fakeDist({ 'chunk-XYZ.js': 'x.setAttribute("data-mep-showcase","")' }));
    assert.equal(result.status, 1);
    assert.match(output(result), /chunk-XYZ\.js/);
    assert.match(output(result), /data-mep-showcase/);
  });

  it('dist có đường dẫn dev/showcase: thoát 1', () => {
    const result = run(fakeDist({ 'main-ABC.js': 'path:"dev/showcase"' }));
    assert.equal(result.status, 1);
    assert.match(output(result), /dev\/showcase/);
  });

  it('dist có config.local.json (khóa PrimeUI của máy dev): thoát 1, không in nội dung file', () => {
    const secret = 'KHOA-BI-MAT-DUNG-IN-RA-12345';
    const result = run(fakeDist({ 'config.local.json': JSON.stringify({ primeLicenseKey: secret }) }));
    assert.equal(result.status, 1);
    assert.match(output(result), /config\.local\.json/);
    assert.ok(!output(result).includes(secret), 'script không được in nội dung config.local.json');
  });

  it('config.local.json trong thư mục con cũng bị bắt', () => {
    const result = run(fakeDist({ 'assets/config.local.json': '{}' }));
    assert.equal(result.status, 1);
  });

  it('config.json bình thường không bị coi là vi phạm', () => {
    assert.equal(run(fakeDist({ 'config.json': '{"apiBaseUrl":"http://x"}' })).status, 0);
  });

  it('thư mục không tồn tại hoặc không có index.html: thoát 1 (đóng theo mặc định)', () => {
    assert.equal(run(path.join(os.tmpdir(), 'mep-khong-ton-tai-xyz')).status, 1);
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'mep-check-dist-empty-'));
    temps.push(dir);
    assert.equal(run(dir).status, 1);
  });
});
