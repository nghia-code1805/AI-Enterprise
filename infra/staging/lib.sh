#!/usr/bin/env bash
# Hàm dùng chung của các script staging (ADR 0031). Được `source`, không chạy trực tiếp.
#
# Biến môi trường (tùy chọn): STAGING_BASE_PORT (mặc định 18000: nginx = gốc + 180, Keycloak = gốc + 280, PostgreSQL = gốc + 432).

# Git Bash đổi đường dẫn kiểu /opt/... trong đối số của chương trình Windows; tắt để lệnh docker nhận đúng chuỗi.
export MSYS_NO_PATHCONV=1
export MSYS2_ARG_CONV_EXCL='*'

# `pwd -W` (Git Bash trên Windows) cho đường dẫn dạng C:/… mà docker.exe hiểu; Linux không có -W nên dùng `pwd`.
STAGING_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && { pwd -W 2>/dev/null || pwd; })"
ROOT="$(cd "$STAGING_DIR/../.." && pwd)"
WORK_DIR="$STAGING_DIR/.work"
DEPLOYED_FILE="$STAGING_DIR/.deployed"
UPSTREAM_FILE="$STAGING_DIR/nginx/dynamic/upstream.conf"
PROJECT="mep-staging"

# Không bao giờ chạm project dev `mep`.
if [ "$PROJECT" = "mep" ]; then
  echo "LỖI: project staging không được trùng project dev 'mep'." >&2
  exit 2
fi

BASE="${STAGING_BASE_PORT:-18000}"
export STAGING_PORT=$((BASE + 180))
export KEYCLOAK_PORT=$((BASE + 280))
export POSTGRES_PORT=$((BASE + 432))

# Thẻ ảnh đang chạy (ghi sau mỗi lần triển khai thành công); chưa có thì dùng thẻ mặc định của compose.
CORE_TAG="staging"
GATEWAY_TAG="staging"
if [ -f "$DEPLOYED_FILE" ]; then
  # shellcheck disable=SC1090
  . "$DEPLOYED_FILE"
fi
export MEP_CORE_IMAGE="mep-core:${CORE_TAG}"
export MEP_INTEGRATION_IMAGE="mep-integration:${GATEWAY_TAG}"

compose() {
  docker compose -p "$PROJECT" -f "$STAGING_DIR/compose.staging.yml" "$@"
}

say() { echo "[$(date +%H:%M:%S)] $*"; }
fail() { echo "THẤT BẠI: $*" >&2; exit 1; }

# Ghi thẻ ảnh đang chạy.
save_deployed() {
  mkdir -p "$WORK_DIR"
  printf 'CORE_TAG=%s\nGATEWAY_TAG=%s\n' "$CORE_TAG" "$GATEWAY_TAG" > "$DEPLOYED_FILE"
}

# Trạng thái health của HEALTHCHECK trong ảnh (gọi readiness ở cổng quản lý): healthy | unhealthy | starting | none | missing.
health_of() {
  local id
  id="$(compose ps -q "$1" 2>/dev/null || true)"
  [ -n "$id" ] || { echo missing; return; }
  docker inspect --format '{{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}' "$id" 2>/dev/null || echo missing
}

# Chờ dịch vụ khỏe tối đa $2 giây (mặc định 240).
wait_healthy() {
  local service="$1" limit="${2:-240}" waited=0 state
  while :; do
    state="$(health_of "$service")"
    [ "$state" = "healthy" ] && return 0
    if [ "$waited" -ge "$limit" ]; then
      compose logs --tail 40 "$service" >&2 || true
      fail "$service chưa khỏe sau ${limit}s (trạng thái: $state)"
    fi
    sleep 3
    waited=$((waited + 3))
  done
}

# Như wait_healthy nhưng trả mã lỗi (1) thay vì thoát, để người gọi hoàn tác.
wait_healthy_soft() {
  local service="$1" limit="${2:-240}" waited=0
  while [ "$(health_of "$service")" != "healthy" ]; do
    [ "$waited" -ge "$limit" ] && return 1
    sleep 3
    waited=$((waited + 3))
  done
}

# Ghi danh sách node cho nginx (các tên core-api-N đối số) bằng đổi tên nguyên tử, rồi nạp lại êm.
set_upstream() {
  local tmp="$UPSTREAM_FILE.tmp" node
  : > "$tmp"
  for node in "$@"; do
    printf 'server %s:8180;\n' "$node" >> "$tmp"
  done
  mv -f "$tmp" "$UPSTREAM_FILE"
  compose exec -T nginx nginx -t >/dev/null 2>&1 || fail "cấu hình nginx không hợp lệ sau khi đổi danh sách node ($*)"
  compose exec -T nginx nginx -s reload >/dev/null
}

# Lấy access token (mật khẩu trực tiếp, client mep-dev-cli: chỉ dev/test). $1 tên người dùng, mật khẩu trùng tên.
token_for() {
  curl -fsS -d grant_type=password -d client_id=mep-dev-cli -d "username=$1" -d "password=$1" \
    "http://localhost:${KEYCLOAK_PORT}/realms/mep/protocol/openid-connect/token" \
    | sed -n 's/.*"access_token":"\([^"]*\)".*/\1/p'
}
