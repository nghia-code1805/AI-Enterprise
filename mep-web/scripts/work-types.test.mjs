import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../..', import.meta.url));
const CORE = join(root, 'mep-core/src/main/java/vn/mep');
const WORK_TYPES = join(root, 'mep-web/src/app/shared/document/work-types.ts');

/** Hằng khai tại chỗ: `String DOCUMENT_TYPE = "SALES_ORDER"`, kể cả hằng của ba loại phiếu kho và loại luồng ngoại lệ. */
const CONSTANT = /String\s+(?:DOCUMENT_TYPE|\w+_FLOW_TYPE)\s*=\s*"([A-Z_]+)"/g;

/** Không phải chứng từ có vòng đời duyệt: chỉ là nguồn của bút toán, hoặc của phiếu kho. */
const NOT_DOCUMENTS = new Set(['PURCHASE_REVALUATION', 'MAINTENANCE_ORDER']);

function javaFiles() {
  return readdirSync(CORE, { recursive: true, encoding: 'utf8' })
    .filter((file) => file.endsWith('.java'))
    .map((file) => readFileSync(join(CORE, file), 'utf8'));
}

test('mọi loại chứng từ của lõi có tên gọi trên giao diện', () => {
  const known = new Set([...readFileSync(WORK_TYPES, 'utf8').matchAll(/^ {2}([A-Z_]+): \{/gm)].map(([, type]) => type));
  const declared = new Set(javaFiles().flatMap((text) => [...text.matchAll(CONSTANT)].map(([, type]) => type)));
  assert.ok(declared.size >= 30, `chỉ đọc được ${declared.size} loại chứng từ của lõi: cách khai đã đổi?`);
  assert.ok(declared.has('SALES_ORDER_EXCEPTION'), 'không đọc được loại luồng ngoại lệ: cách khai đã đổi?');
  assert.deepEqual(
    [...declared].filter((type) => !known.has(type) && !NOT_DOCUMENTS.has(type)),
    [],
  );
});
