// Địa chỉ của stack thử (project compose `mep-m7check`, cổng gốc 19000) và của máy chủ tĩnh e2e. Một nguồn cho
// serve-dist.mjs, playwright.config.ts và shell.spec.ts; stack.sh đặt các biến MEP_E2E_* theo cùng cổng gốc.

const base = Number(process.env.MEP_E2E_PORT_BASE ?? '19000');

/** Cổng cố định: realm mep (client mep-web) chỉ cho origin http://localhost:4300 ở bản build production. */
export const WEB_PORT = 4300;
export const WEB_ORIGIN = `http://localhost:${WEB_PORT}`;

/** Lõi (core-api) của stack thử. */
export const API_URL = process.env.MEP_E2E_API_URL ?? `http://localhost:${base + 180}`;

/** Issuer của realm mep: phải khớp từng ký tự với `iss` trong token (compose đặt KC_HOSTNAME theo cùng URL). */
export const OIDC_AUTHORITY = process.env.MEP_E2E_OIDC_AUTHORITY ?? `http://localhost:${base + 280}/realms/mep`;
