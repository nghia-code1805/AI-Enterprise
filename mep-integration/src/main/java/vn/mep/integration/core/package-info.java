/**
 * Gateway nói chuyện với lõi: gọi REST của lõi bằng token client credentials của Keycloak ({@code CoreApiClient}) và
 * khóa bề mặt HTTP của chính gateway ({@code GatewaySecurityConfiguration}). Kết quả từ hệ thống bên ngoài luôn về lõi
 * qua đường này, gateway không tự ghi sổ sách (mục 9.2, ADR 0013).
 */
@NullMarked
package vn.mep.integration.core;

import org.jspecify.annotations.NullMarked;
