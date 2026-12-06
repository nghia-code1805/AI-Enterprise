// Kiểm thử luật ESLint cục bộ `mep` (chạy bằng `node --test`, xem script `test:tools`).
import path from 'node:path';
import { describe, it } from 'node:test';
import { RuleTester } from 'eslint';
import tseslint from 'typescript-eslint';
import plugin from './mep-plugin.js';

RuleTester.describe = describe;
RuleTester.it = it;
RuleTester.itOnly = it.only;

const webRoot = path.resolve(import.meta.dirname, '..');
/** Tên file ảo dưới `src/app/`. */
const app = (relative) => path.join(webRoot, 'src', 'app', relative);

const tester = new RuleTester({
  languageOptions: { parser: tseslint.parser, sourceType: 'module', ecmaVersion: 'latest' },
});

/** Ca hợp lệ: file `from` (so với src/app) chứa `code`. */
const ok = (from, code, name) => ({ name: name ?? `${from}: ${code}`, filename: app(from), code });
/** Ca vi phạm với đúng một lỗi `messageId`. */
const bad = (from, code, messageId, name) => ({
  name: name ?? `${from}: ${code}`,
  filename: app(from),
  code,
  errors: [{ messageId }],
});

tester.run('mep/layer-boundaries', plugin.rules['layer-boundaries'], {
  valid: [
    // api: chỉ api và gói npm thường
    ok('api/client.ts', "import { Injectable } from '@angular/core'; import { x } from './generated/types';"),
    ok('api/client.ts', "import { x } from '@api/generated/types';"),
    ok('api/client.ts', "import { x } from '../api/other';"),
    // shared (trừ ui): shared, api
    ok('shared/format/money.ts', "import { D } from '../decimal/decimal'; import { T } from '@api/generated/types';"),
    ok('shared/format/money.ts', "import { D } from '@shared/decimal/decimal';"),
    // shared/ui: ui, shared, api, PrimeNG
    ok('shared/ui/button/button.ts', "import { Button } from 'primeng/button'; import { t } from '@primeuix/themes';"),
    ok('shared/ui/button/button.ts', "import { x } from '../theme'; import { y } from '@shared/decimal/decimal';"),
    ok('shared/ui/button/button.ts', "import { z } from '@api/generated/types'; import { w } from '@ui';"),
    // core: core, shared, @ui (chỉ index), api
    ok('core/auth/auth.ts', "import { a } from '@core/http/http'; import { b } from '@shared/decimal/decimal';"),
    ok('core/auth/auth.ts', "import type { c } from '@ui'; import { d } from '@api/generated/types';"),
    ok(
      'core/auth/auth.ts',
      "import type { e } from '../../shared/ui/index';",
      'core: đường tương đối tới shared/ui/index là hợp lệ',
    ),
    ok('core/auth/auth.ts', "import type { e } from '../../shared/ui';", 'core: đường tương đối tới thư mục shared/ui'),
    ok('core/auth/auth.ts', "import type { e } from '../../shared/ui/index.ts';"),
    ok(
      'core/auth/auth.ts',
      "import { type e, type f } from '@ui';",
      'core: mọi specifier là type thì coi là import type',
    ),
    ok('core/auth/auth.ts', "export type { e } from '@ui';", 'core: export type từ @ui'),
    ok('core/auth/auth.spec.ts', "import { c } from '@ui';", 'spec không đóng gói nên được import giá trị từ @ui'),
    ok('app.routes.spec.ts', "import { provideMepUi } from '@ui';", 'spec ở gốc cũng vậy'),
    ok('core/layout/shell.ts', "import { MepNavMenu } from '@ui/shell';", 'core: cổng thứ hai @ui/shell cho gói đầu'),
    ok(
      'core/layout/shell.ts',
      "import { MepNavMenu } from '../../shared/ui/shell';",
      'core: đường tương đối tới shell.ts',
    ),
    ok('app.config.ts', "import { provideMepUi } from '@ui/shell';", 'gốc: @ui/shell'),
    // features/<m>: cùng m, core, shared, @ui, api
    ok('features/sales/order/order.ts', "import { a } from './helper'; import { b } from '../shared-part/x';"),
    ok('features/sales/order/order.ts', "import { a } from '@features/sales/other/x';"),
    ok('features/sales/order/order.ts', "import { a } from '../../../core/auth/auth';"),
    ok(
      'features/sales/order/order.ts',
      "import { a } from '@core/x'; import { b } from '@shared/x'; import { c } from '@ui';",
    ),
    ok('features/sales/order/order.ts', "import { a } from '@api/generated/types';"),
    // dev: dev, core, shared, @ui, api
    ok('dev/showcase/showcase.ts', "import { a } from './demo'; import { b } from '@core/x'; import { c } from '@ui';"),
    ok('dev/showcase/showcase.ts', "import { a } from '@shared/x'; import { b } from '@api/generated/types';"),
    // gốc src/app: mọi lớp, kể cả import() feature; chỉ không PrimeNG và không import sâu vào ui
    ok('app.routes.ts', "export const r = [{ loadChildren: () => import('./features/sales/sales.routes') }];"),
    ok('app.routes.ts', "const m = () => import('@features/sales/sales.routes');"),
    ok('app.config.ts', "import { a } from '@core/x'; import type { b } from '@ui'; import { c } from './app.routes';"),
    ok('app.config.ts', "import { a } from '@shared/x'; import { b } from '@api/generated/types';"),
    ok('app.config.ts', "import type { a } from './shared/ui';"),
    // re-export và import kiểu
    ok('features/sales/index.ts', "export { a } from './order/order'; export * from '@core/x';"),
    ok('core/x.ts', "import type { A } from '@shared/x';"),
    // ngoài src/app thì không xét
    {
      name: 'src/main.ts ngoài src/app',
      filename: path.join(webRoot, 'src', 'main.ts'),
      code: "import { B } from 'primeng/button';",
    },
    {
      name: 'e2e ngoài src/app',
      filename: path.join(webRoot, 'e2e', 'x.ts'),
      code: "import { B } from '../src/app/features/sales/x';",
    },
    // import ra ngoài src/app (không phải lớp nào) không xét
    ok('core/config.ts', "import { env } from '../../environments/environment';"),
    // barrel của chính feature (`@features/<m>`, `../<m>`) là cùng module, không phải feature khác
    ok('features/sales/order/order.ts', "import { a } from '@features/sales';", 'feature import barrel của chính nó'),
    ok(
      'features/sales/order/order.ts',
      "import { a } from '../../sales';",
      'feature import barrel của chính nó (tương đối)',
    ),
    ok('features/sales/index.ts', "export * from '@features/sales/order/order';"),
    ok('app.routes.ts', "const m = () => import('@features/sales');", 'gốc import barrel feature'),
    // đường dẫn kiểu Windows (dấu \\) vẫn được xếp đúng lớp
    {
      name: 'đường dẫn Windows: feature import cùng module',
      filename: 'C:\\proj\\mep-web\\src\\app\\features\\sales\\order\\order.ts',
      code: "import { a } from '@features/sales/other/x'; import { b } from '@core/x';",
    },
    // `import()` không phải literal: không biết đích nên luật không xét (điểm mù đã biết: `import(x)` hiếm; route lazy dùng chuỗi literal)
    ok(
      'features/sales/order/order.ts',
      'const m = (name: string) => import(name);',
      'import() với biểu thức không xét',
    ),
    ok(
      'features/sales/order/order.ts',
      'const m = (n: string) => import(`@features/${n}/x`);',
      'import() template có biểu thức không xét',
    ),
    // import kiểu `import('x').T` hợp lệ
    ok('features/sales/order/order.ts', "type T = import('@core/x').A;", 'TSImportType hợp lệ'),
    // gói npm thường ở mọi lớp
    ok('api/client.ts', "import { of } from 'rxjs'; import Decimal from 'decimal.js';"),
    ok('features/sales/order/order.ts', "import { signalStore } from '@ngrx/signals';"),
  ],
  invalid: [
    // api chỉ api
    bad('api/client.ts', "import { a } from '@core/http/http';", 'layer'),
    bad('api/client.ts', "import { a } from '../core/http/http';", 'layer', 'api: đường tương đối sang core'),
    bad('api/client.ts', "import { a } from '@shared/decimal/decimal';", 'layer'),
    bad('api/client.ts', "import { a } from '@ui';", 'layer'),
    // gói đầu (core, gốc): import giá trị từ barrel @ui kéo cả barrel vào gói đầu; phải qua @ui/shell
    bad('core/auth/auth.ts', "import { c } from '@ui';", 'uiBarrelValue', 'core: import giá trị từ @ui'),
    bad('core/auth/auth.ts', "import { c, type d } from '@ui';", 'uiBarrelValue', 'core: lẫn giá trị và type'),
    bad('core/auth/auth.ts', "import '@ui';", 'uiBarrelValue', 'core: import chỉ để chạy'),
    bad('core/auth/auth.ts', "export { c } from '@ui';", 'uiBarrelValue', 'core: export lại giá trị'),
    bad('core/auth/auth.ts', "const m = () => import('@ui');", 'uiBarrelValue', 'core: import() động'),
    bad(
      'core/auth/auth.ts',
      "import { c } from '../../shared/ui/index';",
      'uiBarrelValue',
      'core: đường tương đối tới index',
    ),
    bad('app.ts', "import { c } from '@ui';", 'uiBarrelValue', 'gốc: import giá trị từ @ui'),
    bad('app.config.ts', "import { c } from './shared/ui';", 'uiBarrelValue', 'gốc: tương đối tới thư mục ui'),
    bad('api/client.ts', "import { a } from '@features/sales/x';", 'layer'),
    bad('api/client.ts', "import { B } from 'primeng/button';", 'primeng'),
    // shared (trừ ui)
    bad('shared/format/money.ts', "import { a } from '@core/x';", 'layer'),
    bad('shared/format/money.ts', "import { a } from '@ui';", 'layer', 'shared không import ui kể cả index'),
    bad('shared/format/money.ts', "import { a } from '../ui/button/button';", 'layer'),
    bad('shared/format/money.ts', "import { a } from '@features/sales/x';", 'layer'),
    bad('shared/format/money.ts', "import { B } from 'primeng/button';", 'primeng'),
    bad('shared/format/money.ts', "import { a } from '../../app.config';", 'layer', 'shared không import gốc app'),
    // shared/ui
    bad('shared/ui/button/button.ts', "import { a } from '@core/x';", 'layer'),
    bad('shared/ui/button/button.ts', "import { a } from '../../../core/x';", 'layer'),
    bad('shared/ui/button/button.ts', "import { a } from '@features/sales/x';", 'layer'),
    // core
    bad('core/auth/auth.ts', "import { a } from '@features/sales/x';", 'layer'),
    bad('core/auth/auth.ts', "import { a } from '@ui/table/x';", 'deepUi'),
    bad(
      'core/auth/auth.ts',
      "import { a } from '../../shared/ui/table/x';",
      'deepUi',
      'core: đường tương đối sâu vào ui',
    ),
    bad('core/auth/auth.ts', "import { B } from 'primeng/button';", 'primeng'),
    bad('core/auth/auth.ts', "import { a } from '../../dev/x';", 'layer'),
    bad('core/auth/auth.ts', "import { a } from '../../app.config';", 'layer'),
    // features
    bad(
      'features/sales/order/order.ts',
      "import { a } from '../../accounting/x';",
      'crossFeature',
      '../accounting/x từ feature khác',
    ),
    bad('features/sales/order/order.ts', "import { a } from '@features/accounting/x';", 'crossFeature'),
    bad('features/sales/order/order.ts', "import { a } from '@ui/table/x';", 'deepUi', '@ui/table/x từ feature'),
    bad('features/sales/order/order.ts', "import { B } from 'primeng/button';", 'primeng'),
    bad('features/sales/order/order.ts', "import { t } from '@primeuix/themes';", 'primeng'),
    bad(
      'features/sales/order/order.ts',
      "const m = () => import('primeng/button');",
      'primeng',
      "import('primeng/button')",
    ),
    bad('features/sales/order/order.ts', "const m = () => import('@features/accounting/x');", 'crossFeature'),
    bad('features/sales/order/order.ts', "export { a } from '../../accounting/x';", 'crossFeature'),
    bad('features/sales/order/order.ts', "export * from '@features/accounting/x';", 'crossFeature'),
    bad(
      'features/sales/order/order.ts',
      "import type { A } from '@features/accounting/x';",
      'crossFeature',
      'import chỉ kiểu cũng tính',
    ),
    bad('features/sales/order/order.ts', "import { a } from '../../../dev/x';", 'layer'),
    bad('features/sales/order/order.ts', "import { a } from '../../../app.config';", 'layer'),
    // dev
    bad('dev/showcase/showcase.ts', "import { a } from '@features/sales/x';", 'layer'),
    bad('dev/showcase/showcase.ts', "import { B } from 'primeng/button';", 'primeng'),
    bad('dev/showcase/showcase.ts', "import { a } from '@ui/table/x';", 'deepUi'),
    // gốc src/app
    bad('app.config.ts', "import { B } from 'primeng/button';", 'primeng'),
    bad('app.config.ts', "import { a } from '@ui/table/x';", 'deepUi'),
    bad('app.config.ts', "import { a } from '@ui/shell/x';", 'deepUi', 'không có cổng con dưới @ui/shell'),
    bad('shared/format/money.ts', "import { a } from '@ui/shell';", 'layer', 'shared không import ui, kể cả shell'),
    bad('app.config.ts', "import { a } from './shared/ui/table/x';", 'deepUi', 'gốc: tương đối sâu vào ui'),
    bad('app.routes.ts', "const m = () => import('primeng/button');", 'primeng'),
    // TSImportType
    bad(
      'features/sales/order/order.ts',
      "type T = import('@features/accounting/x').A;",
      'crossFeature',
      'TSImportType sang feature khác',
    ),
    bad('core/x.ts', "type T = import('@features/sales/x').A;", 'layer', 'TSImportType sang lớp không được phép'),
    bad(
      'features/sales/order/order.ts',
      "type T = import('primeng/button').Button;",
      'primeng',
      'TSImportType tới PrimeNG',
    ),
    // đường dẫn Windows
    {
      name: 'đường dẫn Windows: feature import feature khác',
      filename: 'C:\\proj\\mep-web\\src\\app\\features\\sales\\order\\order.ts',
      code: "import { a } from '@features/accounting/x';",
      errors: [{ messageId: 'crossFeature' }],
    },
    {
      name: 'đường dẫn Windows: api import core',
      filename: 'C:\\proj\\mep-web\\src\\app\\api\\client.ts',
      code: "import { a } from '@core/x';",
      errors: [{ messageId: 'layer' }],
    },
    // thư mục lạ dưới src/app không được đặc quyền gốc
    bad('weird/x.ts', "import { a } from '@core/x';", 'unknownLayer', 'file trong thư mục lạ'),
    bad('weird/x.ts', 'export const a = 1;', 'unknownLayer', 'thư mục lạ, không có import'),
    bad('core/x.ts', "import { a } from '../weird/x';", 'unknownLayer', 'import tới thư mục lạ'),
    bad('app.config.ts', "import { a } from './weird/x';", 'unknownLayer', 'gốc import thư mục lạ'),
  ],
});

tester.run('mep/no-number-coercion', plugin.rules['no-number-coercion'], {
  valid: [
    ok('features/sales/order/order.ts', 'const a = -1; const b = +1; const c = 1 + 2;'),
    ok(
      'features/sales/order/order.ts',
      'const ok = Number.isInteger(page) && Number.isFinite(page); const m = Number.MAX_SAFE_INTEGER;',
    ),
    ok('core/x.ts', 'const label = String(order.amount); const s = `${order.amount}`;'),
    // shared/decimal được phép
    ok(
      'shared/decimal/decimal.ts',
      'const n = Number(x); const m = +x; const p = parseFloat(y); const q = parseInt(z, 10);',
      'Number trong shared/decimal',
    ),
    ok('shared/decimal/internal/x.ts', 'const n = new Number(x);'),
    // mã sinh tự động
    ok('api/generated/types.ts', 'const n = Number(x);'),
    // ngoài src/app
    { name: 'ngoài src/app', filename: path.join(webRoot, 'src', 'main.ts'), code: 'const n = Number(x);' },
  ],
  invalid: [
    bad('features/sales/order/order.ts', 'const n = Number(order.amount);', 'coercion', 'Number(order.amount)'),
    bad('features/sales/order/order.ts', 'const t = +total;', 'coercion', '+total'),
    bad('features/sales/order/order.ts', 'const n = new Number(x);', 'coercion'),
    bad('features/sales/order/order.ts', 'const n = parseFloat(x);', 'coercion'),
    bad('features/sales/order/order.ts', 'const n = parseInt(x, 10);', 'coercion'),
    bad('features/sales/order/order.ts', 'const n = Number.parseFloat(x);', 'coercion'),
    bad('features/sales/order/order.ts', 'const n = Number.parseInt(x, 10);', 'coercion'),
    bad('features/sales/order/order.ts', "const n = +'12.5';", 'coercion', "+'12.5' (chuỗi không phải literal số)"),
    bad('features/sales/order/order.ts', 'const n = +(a.b);', 'coercion'),
    bad('features/sales/order/order.ts', 'const ns = list.map(Number);', 'coercion', 'truyền Number làm hàm'),
    bad('features/sales/order/order.ts', 'const ns = list.map(parseFloat);', 'coercion'),
    bad('core/x.ts', 'const n = Number(x);', 'coercion'),
    bad('shared/format/money.ts', 'const n = Number(x);', 'coercion', 'shared ngoài decimal vẫn cấm'),
    bad(
      'shared/decimalish/x.ts',
      'const n = Number(x);',
      'coercion',
      'tiền tố giống shared/decimal nhưng khác thư mục',
    ),
    bad('app.config.ts', 'const n = +x;', 'coercion'),
  ],
});
