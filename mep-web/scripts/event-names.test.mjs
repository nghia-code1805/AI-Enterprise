import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../..', import.meta.url));
const CORE = join(root, 'mep-core/src/main/java/vn/mep');
const NAMES = readFileSync(join(root, 'mep-web/src/app/features/accounting/common/names.ts'), 'utf8');
const RULES = readFileSync(join(CORE, 'accounting/internal/posting/DefaultPostingRules.java'), 'utf8');

/** Mã sự kiện hạch toán viết trong code của lõi. */
const CODE = /"((?:FA|FIN|HR|INV|MFG|PUR|SAL)(?:-[A-Z]{2,6}){1,2})"/g;

const codesIn = (text) => [...text.matchAll(CODE)].map(([, code]) => code);
/** Phần thân của một hằng trong `names.ts`. */
const block = (name) => {
  const start = NAMES.indexOf(`export const ${name}`);
  return NAMES.slice(start, NAMES.indexOf('\n}', start) === -1 ? undefined : NAMES.indexOf(';\n', start));
};
const quoted = (text) => [...text.matchAll(/'([A-Z]+(?:-[A-Z]+)+)'/g)].map(([, code]) => code);

test('mọi sự kiện hạch toán của lõi có tên gọi trên giao diện', () => {
  const declared = new Set(
    readdirSync(CORE, { recursive: true, encoding: 'utf8' })
      .filter((file) => file.endsWith('.java'))
      .flatMap((file) => codesIn(readFileSync(join(CORE, file), 'utf8'))),
  );
  assert.ok(declared.size >= 40, `chỉ đọc được ${declared.size} mã sự kiện của lõi: cách khai đã đổi?`);
  assert.deepEqual(quoted(block('EVENT_NAME')).sort(), [...declared].sort());
});

test('đúng những sự kiện không có quy tắc mặc định là loại ghi ngược bút toán gốc', () => {
  const ruled = new Set(codesIn(RULES));
  assert.deepEqual(
    quoted(block('MIRRORED_EVENTS')).sort(),
    quoted(block('EVENT_NAME'))
      .filter((code) => !ruled.has(code))
      .sort(),
  );
});
