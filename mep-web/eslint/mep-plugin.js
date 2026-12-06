// @ts-check
/**
 * Plugin ESLint cục bộ `mep`: hai luật bảo vệ kiến trúc của `mep-web` (ADR 0018).
 *
 * - `mep/layer-boundaries`: ranh giới giữa các lớp trong `src/app/`.
 * - `mep/no-number-coercion`: cấm ép tiền, số lượng (chuỗi decimal) sang số thực của JavaScript.
 *
 * Cùng kiểu module (CommonJS) với `eslint.config.js`. Lớp của một file suy ra từ đường dẫn so với `src/app/`;
 * file ngoài `src/app/` không bị xét.
 */
'use strict';

const path = require('node:path');

const APP_MARKER = '/src/app/';

/** Đường dẫn của file so với `src/app/` (dấu `/`), hoặc `null` nếu file nằm ngoài `src/app/`. */
function appRelativePath(filename) {
  const normalized = filename.replace(/\\/g, '/');
  const index = normalized.lastIndexOf(APP_MARKER);
  return index === -1 ? null : normalized.slice(index + APP_MARKER.length);
}

/**
 * Lớp của một đường dẫn so với `src/app/`.
 * @param {string} rel
 * @returns {{ layer: 'api' | 'shared' | 'ui' | 'core' | 'feature' | 'dev' | 'root' | 'unknown', module?: string }}
 */
function classify(rel) {
  const segments = rel.split('/').filter(Boolean);
  switch (segments[0]) {
    case 'api':
      return { layer: 'api' };
    case 'core':
      return { layer: 'core' };
    case 'dev':
      return { layer: 'dev' };
    case 'shared':
      return { layer: segments[1] === 'ui' ? 'ui' : 'shared' };
    case 'features':
      // `features/<m>/…` và barrel `features/<m>` (không phần mở rộng) cùng thuộc module `m`; file ngay dưới `features/` thì không.
      return segments.length > 2 || (segments.length === 2 && !/\.[a-z]+$/i.test(segments[1]))
        ? { layer: 'feature', module: segments[1] }
        : { layer: 'feature' };
    default:
      // Chỉ file nằm thẳng ở `src/app` (app.ts, app.config.ts, app.routes.ts…) là gốc ứng dụng; thư mục lạ không có
      // đặc quyền gốc (gốc import được mọi lớp): phải thêm vào danh sách trên có chủ ý.
      return segments.length <= 1 ? { layer: 'root' } : { layer: 'unknown', module: segments[0] };
  }
}

/** Lớp nào được import lớp nào (feature chỉ cùng module, xử lý riêng). Gốc ứng dụng import được mọi lớp. */
const ALLOWED = {
  api: ['api'],
  shared: ['shared', 'api'],
  ui: ['ui', 'shared', 'api'],
  core: ['core', 'shared', 'api'],
  feature: ['feature', 'core', 'shared', 'api'],
  dev: ['dev', 'core', 'shared', 'api'],
  root: ['root', 'api', 'shared', 'ui', 'core', 'feature', 'dev'],
};

/**
 * Lớp thuộc gói đầu (chạy lúc khởi động): chỉ được `import type` từ barrel `@ui` (`index.ts`); giá trị phải qua `@ui/shell`.
 * Import giá trị từ barrel trong gói đầu kéo cả barrel (bảng, tra cứu, `AutoComplete`…, hơn 500 kB) vào gói đầu.
 */
const BARREL_TYPE_ONLY = new Set(['core', 'root']);

/** Lớp được import `@ui` (chỉ qua `index.ts`). `api` và `shared` không phụ thuộc vào `mep-ui`. */
const MAY_USE_UI_INDEX = new Set(['core', 'feature', 'dev', 'root']);

const LAYER_LABEL = {
  api: 'api',
  shared: 'shared',
  ui: 'shared/ui (mep-ui)',
  core: 'core',
  feature: 'features',
  dev: 'dev',
  root: 'gốc src/app',
};

const ALIASES = [
  ['@api/', 'api/'],
  ['@core/', 'core/'],
  ['@shared/', 'shared/'],
  ['@features/', 'features/'],
];

/** Đích của một câu import: PrimeNG, một file trong `src/app`, ngoài `src/app`, hoặc gói npm thường. */
function resolveTarget(specifier, sourceRel) {
  if (specifier === 'primeng' || specifier.startsWith('primeng/') || specifier.startsWith('@primeuix/')) {
    return { kind: 'primeng' };
  }
  if (specifier === '@ui') return { kind: 'app', rel: 'shared/ui' };
  if (specifier.startsWith('@ui/')) return { kind: 'app', rel: `shared/ui/${specifier.slice(4)}` };
  for (const [alias, target] of ALIASES) {
    if (specifier.startsWith(alias)) return { kind: 'app', rel: target + specifier.slice(alias.length) };
  }
  if (specifier.startsWith('.')) {
    const joined = path.posix.normalize(path.posix.join(path.posix.dirname(sourceRel), specifier));
    if (joined === '..' || joined.startsWith('../')) return { kind: 'outside' };
    return { kind: 'app', rel: joined === '.' ? '' : joined };
  }
  return { kind: 'package' };
}

/** `shared/ui`, `shared/ui/index` (kể cả `.ts`) và `shared/ui/shell` là hai cổng công khai của mep-ui (xem `shell.ts`). */
function isUiIndex(rel) {
  return /^shared\/ui(\/(index|shell)(\.ts)?)?\/?$/.test(rel);
}

/** `shared/ui/shell` (cổng của gói đầu), khác barrel `index.ts`. */
function isUiShell(rel) {
  return /^shared\/ui\/shell(\.ts)?\/?$/.test(rel);
}

/** Tên chuỗi của nguồn import (chuỗi hoặc template không có biểu thức), hoặc `null`. */
function stringValue(node) {
  if (!node) return null;
  if (node.type === 'Literal' && typeof node.value === 'string') return node.value;
  if (node.type === 'TemplateLiteral' && node.expressions.length === 0 && node.quasis.length === 1) {
    return node.quasis[0].value.cooked ?? null;
  }
  return null;
}

/** @returns {{ messageId: string, data: Record<string, string> } | null} */
function violation(sourceRel, specifier, typeOnly) {
  const target = resolveTarget(specifier, sourceRel);
  const from = classify(sourceRel);
  if (target.kind === 'primeng') {
    return from.layer === 'ui' ? null : { messageId: 'primeng', data: { spec: specifier } };
  }
  if (target.kind !== 'app') return null;

  const to = classify(target.rel);
  // File nằm trong thư mục lạ do `Program` báo một lần; ở đây chỉ báo import tới thư mục lạ.
  if (from.layer === 'unknown') return null;
  if (to.layer === 'unknown') return { messageId: 'unknownLayer', data: { dir: to.module ?? '' } };
  const fromLabel = from.layer === 'feature' ? `features/${from.module ?? ''}` : LAYER_LABEL[from.layer];
  const toLabel = to.layer === 'feature' ? `features/${to.module ?? ''}` : LAYER_LABEL[to.layer];
  const layerViolation = {
    messageId: 'layer',
    data: { from: fromLabel, to: toLabel, spec: specifier, allowed: allowedText(from) },
  };

  if (to.layer === 'ui' && from.layer !== 'ui') {
    if (!MAY_USE_UI_INDEX.has(from.layer)) return layerViolation;
    if (!isUiIndex(target.rel)) return { messageId: 'deepUi', data: { spec: specifier } };
    // File kiểm thử không vào gói nên được import giá trị từ barrel.
    const isSpec = /\.spec\.ts$/.test(sourceRel);
    if (BARREL_TYPE_ONLY.has(from.layer) && !typeOnly && !isUiShell(target.rel) && !isSpec) {
      return { messageId: 'uiBarrelValue', data: { spec: specifier } };
    }
    return null;
  }
  if (!ALLOWED[from.layer].includes(to.layer)) return layerViolation;
  if (from.layer === 'feature' && to.layer === 'feature' && from.module !== to.module) {
    return { messageId: 'crossFeature', data: { from: fromLabel, to: toLabel, spec: specifier } };
  }
  return null;
}

function allowedText(from) {
  const names = ALLOWED[from.layer].map((layer) =>
    layer === 'feature' && from.layer === 'feature' ? `features/${from.module ?? ''}` : LAYER_LABEL[layer],
  );
  if (MAY_USE_UI_INDEX.has(from.layer)) names.push('"@ui" (chỉ index.ts)');
  return names.join(', ');
}

/** @type {import('eslint').Rule.RuleModule} */
const layerBoundaries = {
  meta: {
    type: 'problem',
    docs: { description: 'Giữ ranh giới giữa các lớp api, shared, shared/ui, core, features và dev trong src/app.' },
    schema: [],
    messages: {
      layer:
        'Lớp "{{from}}" không được import lớp "{{to}}" ("{{spec}}"). Lớp này chỉ được import: {{allowed}}. ' +
        'Cách sửa: chuyển phần dùng chung xuống `shared` hoặc `api`, hoặc để `core`/gốc ứng dụng ghép hai bên.',
      unknownLayer:
        'Thư mục "src/app/{{dir}}" không thuộc lớp nào (api, core, shared, features, dev) nên không được import hay bị import. ' +
        'Cách sửa: đặt code vào một lớp có sẵn; muốn thêm lớp mới thì sửa `classify` và ma trận ở eslint/mep-plugin.js kèm ADR 0018.',
      crossFeature:
        'Feature "{{from}}" không được import feature "{{to}}" ("{{spec}}"). ' +
        'Cách sửa: đưa phần dùng chung vào `shared` hoặc `core`; dữ liệu của module khác lấy qua API của lõi.',
      deepUi:
        'Không import sâu vào mep-ui ("{{spec}}"). Chỉ import từ "@ui" (src/app/shared/ui/index.ts) hoặc "@ui/shell" (shell.ts, cho gói đầu). ' +
        'Cách sửa: nếu thiếu thành phần thì export nó ở shared/ui/index.ts rồi import từ "@ui".',
      uiBarrelValue:
        'Gói đầu (core, gốc src/app) không import giá trị từ barrel "@ui" ("{{spec}}"): cả barrel bị kéo vào gói đầu. ' +
        'Cách sửa: import giá trị từ "@ui/shell" (src/app/shared/ui/shell.ts); `import type` từ "@ui" vẫn được. Thiếu mục thì thêm vào shell.ts.',
      primeng:
        'PrimeNG ("{{spec}}") chỉ được import trong src/app/shared/ui. ' +
        'Cách sửa: dùng thành phần bọc từ "@ui", hoặc thêm bản bọc mới ở shared/ui và export ở index.ts.',
    },
  },
  create(context) {
    const sourceRel = appRelativePath(context.filename);
    if (sourceRel === null) return {};

    /** @param {import('estree').Node} node @param {string | null} specifier @param {boolean} [typeOnly] */
    const check = (node, specifier, typeOnly = false) => {
      if (specifier === null) return;
      const found = violation(sourceRel, specifier, typeOnly);
      if (found) context.report({ node, messageId: /** @type {any} */ (found.messageId), data: found.data });
    };

    return {
      Program: (/** @type {any} */ node) => {
        const own = classify(sourceRel);
        if (own.layer === 'unknown') {
          context.report({ node, messageId: 'unknownLayer', data: { dir: own.module ?? '' } });
        }
      },
      ImportDeclaration: (/** @type {any} */ node) =>
        check(
          node.source,
          stringValue(node.source),
          node.importKind === 'type' ||
            (node.specifiers.length > 0 && node.specifiers.every((/** @type {any} */ x) => x.importKind === 'type')),
        ),
      ExportNamedDeclaration: (/** @type {any} */ node) =>
        node.source &&
        check(
          node.source,
          stringValue(node.source),
          node.exportKind === 'type' ||
            (node.specifiers.length > 0 && node.specifiers.every((/** @type {any} */ x) => x.exportKind === 'type')),
        ),
      ExportAllDeclaration: (/** @type {any} */ node) =>
        check(node.source, stringValue(node.source), node.exportKind === 'type'),
      ImportExpression: (node) => check(node.source, stringValue(node.source)),
      // `import('x').Kiểu` và `import x = require('x')` của TypeScript
      TSImportType: (/** @type {any} */ node) =>
        check(node, stringValue(node.argument?.literal ?? node.argument), true),
      TSExternalModuleReference: (/** @type {any} */ node) => check(node, stringValue(node.expression)),
    };
  },
};

const COERCERS = new Set(['Number', 'parseFloat', 'parseInt']);
const NUMBER_PARSERS = new Set(['parseFloat', 'parseInt']);

/** Nơi được phép làm tròn và tính toán (decimal.js) và mã sinh tự động. */
function isCoercionExempt(rel) {
  return rel.startsWith('shared/decimal/') || rel.startsWith('api/generated/');
}

/** @type {import('eslint').Rule.RuleModule} */
const noNumberCoercion = {
  meta: {
    type: 'problem',
    docs: { description: 'Cấm ép tiền và số lượng (chuỗi decimal) sang số thực của JavaScript.' },
    schema: [],
    messages: {
      coercion:
        'Không ép sang số thực của JavaScript ({{what}}): tiền, số lượng và version là chuỗi decimal. ' +
        'Cách sửa: giữ nguyên chuỗi, hoặc tính toán và so sánh qua `src/app/shared/decimal`.',
    },
  },
  create(context) {
    const rel = appRelativePath(context.filename);
    if (rel === null || isCoercionExempt(rel)) return {};

    /** @param {import('estree').Node} node @param {string} what */
    const report = (node, what) => context.report({ node, messageId: 'coercion', data: { what } });

    /** `.map(Number)`, `.map(parseFloat)`: truyền hàm ép kiểu làm đối số. */
    const checkArguments = (/** @type {import('estree').Node[]} */ args) => {
      for (const arg of args) {
        if (arg.type === 'Identifier' && COERCERS.has(arg.name)) report(arg, `truyền ${arg.name} làm hàm`);
      }
    };

    return {
      CallExpression(node) {
        if (node.callee.type === 'Identifier' && COERCERS.has(node.callee.name)) report(node, `${node.callee.name}(…)`);
        checkArguments(node.arguments);
      },
      NewExpression(node) {
        if (node.callee.type === 'Identifier' && node.callee.name === 'Number') report(node, 'new Number(…)');
        checkArguments(node.arguments);
      },
      MemberExpression(node) {
        if (
          node.object.type === 'Identifier' &&
          node.object.name === 'Number' &&
          !node.computed &&
          node.property.type === 'Identifier' &&
          NUMBER_PARSERS.has(node.property.name)
        ) {
          report(node, `Number.${node.property.name}`);
        }
      },
      UnaryExpression(node) {
        if (node.operator !== '+') return;
        const operand = node.argument;
        if (operand.type === 'Literal' && typeof operand.value === 'number') return;
        report(node, '+ một ngôi');
      },
    };
  },
};

module.exports = {
  meta: { name: 'eslint-plugin-mep', version: '1.0.0' },
  rules: {
    'layer-boundaries': layerBoundaries,
    'no-number-coercion': noNumberCoercion,
  },
};
