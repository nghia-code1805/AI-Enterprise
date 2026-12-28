import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../..', import.meta.url));
const CORE = join(root, 'mep-core/src/main/java/vn/mep');
const CATALOG = join(root, 'mep-web/src/app/features/imports/import-kinds.ts');

const KIND = /public String kind\(\) \{\s*return "([A-Z_]+)";/;
const TARGET = /class (\w+)[^{]*?(?:implements ImportTarget|extends (\w+ImportTarget))\b/;

/** Quyền trong mọi `hasAuthority('…')`, `hasAllAuthorities('…', '…')` của một lớp. */
const authorities = (text) =>
  [...text.matchAll(/has(?:Authority|AllAuthorities)\(([^)]*)\)/g)].flatMap(([, list]) =>
    [...list.matchAll(/'([a-z-]+\.[a-z-]+:[a-z]+)'/g)].map(([, code]) => code),
  );

/** Loại tệp của lõi và các quyền nó đòi, đọc từ mã nguồn. */
function coreKinds() {
  const targets = new Map();
  for (const file of readdirSync(CORE, { recursive: true, encoding: 'utf8' })) {
    if (file.endsWith('ImportTarget.java')) {
      const text = readFileSync(join(CORE, file), 'utf8');
      const found = TARGET.exec(text);
      if (found !== null) {
        targets.set(found[1], { parent: found[2], kind: KIND.exec(text)?.[1], codes: authorities(text) });
      }
    }
  }
  return new Map(
    [...targets.values()]
      .filter(({ kind }) => kind !== undefined)
      .map(({ kind, codes, parent }) => [
        kind,
        [...new Set(codes.length > 0 ? codes : targets.get(parent)?.codes)].sort(),
      ]),
  );
}

/** Danh mục của giao diện: mỗi dòng `MÃ: {…}` hoặc `MÃ: OPENING_BALANCE`. */
function webKinds() {
  const text = readFileSync(CATALOG, 'utf8');
  const codesIn = (block) =>
    [...(/permissions: \[([^\]]*)\]/.exec(block)?.[1] ?? '').matchAll(/'([^']+)'/g)].map(([, code]) => code).sort();
  const shared = codesIn(/const OPENING_BALANCE[\s\S]*?\n\};/.exec(text)?.[0] ?? '');
  const body = /const IMPORT_KINDS[^=]*= \{([\s\S]*?)\n\};/.exec(text)?.[1] ?? '';
  return new Map(
    body
      .split(/\n(?= {2}[A-Z_]+: )/)
      .map((block) => [/^\s*(?:\/\/.*\s+)?([A-Z_]+): /.exec(block)?.[1], block])
      .filter(([kind]) => kind !== undefined)
      .map(([kind, block]) => [kind, block.includes(': OPENING_BALANCE') ? shared : codesIn(block)]),
  );
}

test('mọi loại tệp nhập của lõi có ở giao diện, với đúng các quyền lõi đòi', () => {
  const core = coreKinds();
  assert.ok(core.size >= 31, `chỉ đọc được ${core.size} loại tệp nhập của lõi: cách khai đã đổi?`);
  for (const [kind, codes] of core) {
    assert.ok(codes.length > 0, `không đọc được quyền của ${kind}`);
  }
  assert.deepEqual(Object.fromEntries([...webKinds()].sort()), Object.fromEntries([...core].sort()));
});
