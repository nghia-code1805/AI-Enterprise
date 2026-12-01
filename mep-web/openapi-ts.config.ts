import { defineConfig } from '@hey-api/openapi-ts';

/**
 * Sinh kiểu TypeScript từ hợp đồng OpenAPI của lõi (chỉ kiểu, không SDK, không runtime trong bundle).
 * Không sửa tay `src/app/api/generated/**`: đổi `docs/api/openapi.json` rồi chạy `npm run gen:api`.
 */
export default defineConfig({
  input: '../docs/api/openapi.json',
  output: {
    path: 'src/app/api/generated',
    // Không formatter/lint sau sinh: Prettier và ESLint đã bỏ qua thư mục này.
    postProcess: [],
  },
  plugins: ['@hey-api/typescript'],
});
