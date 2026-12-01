// @ts-check
const eslint = require('@eslint/js');
const { defineConfig } = require('eslint/config');
const tseslint = require('typescript-eslint');
const angular = require('angular-eslint');
const eslintComments = require('@eslint-community/eslint-plugin-eslint-comments');
const mep = require('./eslint/mep-plugin');

module.exports = defineConfig([
  {
    // Mã sinh tự động và đầu ra build không lint.
    ignores: [
      'dist/**',
      '.angular/**',
      'node_modules/**',
      'src/app/api/generated/**',
      'playwright-report/**',
      'test-results/**',
    ],
  },
  {
    files: ['**/*.ts'],
    extends: [
      eslint.configs.recommended,
      tseslint.configs.recommended,
      tseslint.configs.stylistic,
      angular.configs.tsRecommended,
    ],
    processor: angular.processInlineTemplates,
    rules: {
      '@angular-eslint/directive-selector': [
        'error',
        {
          type: 'attribute',
          prefix: 'mep',
          style: 'camelCase',
        },
      ],
      '@angular-eslint/component-selector': [
        'error',
        {
          type: 'element',
          prefix: 'mep',
          style: 'kebab-case',
        },
      ],
    },
  },
  {
    // Kiểm kiểu (typed lint): `"1000" + 1` là lỗi dù không có `Number()`. projectService tìm tsconfig.app.json
    // và tsconfig.spec.json qua `references` của tsconfig.json nên spec cũng được kiểm.
    files: ['src/**/*.ts'],
    languageOptions: {
      parserOptions: {
        projectService: true,
        tsconfigRootDir: __dirname,
      },
    },
    rules: {
      '@typescript-eslint/restrict-plus-operands': [
        'error',
        {
          allowAny: false,
          allowBoolean: false,
          allowNullish: false,
          allowNumberAndString: false,
          allowRegExp: false,
          skipCompoundAssignments: false,
        },
      ],
    },
  },
  {
    // Tắt luật phải có lý do sau `--`, và không tắt toàn bộ luật.
    files: ['src/**/*.ts'],
    plugins: { '@eslint-community/eslint-comments': eslintComments },
    rules: {
      '@eslint-community/eslint-comments/require-description': ['error', { ignore: ['eslint-enable'] }],
      '@eslint-community/eslint-comments/no-unlimited-disable': 'error',
    },
  },
  {
    // Luật kiến trúc cục bộ (eslint/mep-plugin.js): ranh giới lớp và cấm ép số tiền/số lượng.
    files: ['src/app/**/*.ts'],
    plugins: { mep },
    rules: {
      'mep/layer-boundaries': 'error',
      'mep/no-number-coercion': 'error',
    },
  },
  {
    // Chỉ shared/decimal được dùng decimal.js (làm tròn HALF_UP một chỗ, ADR 0015); nơi khác dùng hàm của nó.
    files: ['src/app/**/*.ts'],
    ignores: ['src/app/shared/decimal/**'],
    rules: {
      'no-restricted-imports': [
        'error',
        {
          paths: [
            {
              name: 'decimal.js',
              message:
                'Chỉ shared/decimal được import decimal.js; dùng hàm của shared/decimal (sum, multiply, roundHalfUp, compare…).',
            },
          ],
          patterns: [{ regex: '^decimal\.js/', message: 'Chỉ shared/decimal được import decimal.js.' }],
        },
      ],
    },
  },
  {
    files: ['**/*.html'],
    extends: [angular.configs.templateRecommended, angular.configs.templateAccessibility],
    rules: {},
  },
]);
