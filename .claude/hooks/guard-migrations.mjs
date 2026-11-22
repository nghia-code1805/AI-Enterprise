#!/usr/bin/env node
/**
 * Hook PreToolUse (Edit|Write): hỏi lại người dùng trước khi sửa một migration Flyway đã có trên nhánh main.
 *
 * Migration đã lên main coi như đã (hoặc sắp) chạy ở môi trường thật. Quy tắc dự án: không sửa migration đã chạy;
 * đổi cấu trúc bằng migration MỚI theo hai bước (CLAUDE.md, mục Flyway; ADR 0005). Migration chỉ có trên nhánh
 * tính năng thì vẫn sửa tự do. Không có git hoặc chưa có commit nào thì cho qua.
 */
import { execFileSync } from 'node:child_process';
import { existsSync, readFileSync } from 'node:fs';
import { dirname, relative, resolve, sep } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..');

let input;
try {
  input = JSON.parse(readFileSync(0, 'utf8') || '{}');
} catch {
  process.exit(0);
}

const filePath = input.tool_input?.file_path;
if (!filePath) process.exit(0);
const abs = resolve(input.cwd ?? ROOT, filePath);
const rel = relative(ROOT, abs).split(sep).join('/');
if (!/^mep-core\/src\/main\/resources\/db\/migration\/[^/]+\/[^/]+\.sql$/.test(rel) || !existsSync(abs)) {
  process.exit(0);
}

const shippedOn = ['main', 'origin/main'].find((ref) => {
  try {
    execFileSync('git', ['cat-file', '-e', `${ref}:${rel}`], { cwd: ROOT, stdio: 'ignore', timeout: 5000 });
    return true;
  } catch {
    return false;
  }
});
if (!shippedOn) process.exit(0);

process.stdout.write(JSON.stringify({
  hookSpecificOutput: {
    hookEventName: 'PreToolUse',
    permissionDecision: 'ask',
    permissionDecisionReason:
      `Migration ${rel} đã có trên ${shippedOn} nên có thể đã chạy ở môi trường thật (Flyway sẽ báo sai checksum). `
      + 'Quy tắc: không sửa migration đã chạy; tạo migration mới và đổi cấu trúc theo hai bước. '
      + 'Chỉ đồng ý nếu chắc chắn file này chưa từng chạy ở môi trường nào.',
  },
}));
