#!/usr/bin/env bash
# Staging cục bộ (ADR 0031): dựng, chạy và dọn bộ hai core-api + nginx + worker + gateway + Keycloak + PostgreSQL.
#
#   bash infra/staging/staging.sh build [thẻ]   dựng JAR (bỏ qua bằng MEP_STAGING_SKIP_PACKAGE=1) và hai ảnh với thẻ đã cho (mặc định: staging)
#   bash infra/staging/staging.sh up            chạy cả bộ bằng các ảnh đang có (lần đầu: dựng thẻ `staging` nếu chưa có ảnh)
#   bash infra/staging/staging.sh status        trạng thái health từng dịch vụ và danh sách node của nginx
#   bash infra/staging/staging.sh down          `down -v` CHỈ project mep-staging (xóa dữ liệu staging, không đụng dữ liệu dev)
#
# Cần Docker và JDK 21 (xem CLAUDE.md, mục Lệnh) cho bước build. Cổng: xem lib.sh.
set -euo pipefail
# shellcheck source=lib.sh
. "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

build_images() {
  local tag="${1:-staging}"
  cd "$ROOT"
  if [ "${MEP_STAGING_SKIP_PACKAGE:-0}" != "1" ]; then
    say "dựng JAR (./mvnw -B package -DskipTests)"
    ./mvnw -B -q package -DskipTests
  fi
  say "dựng ảnh mep-core:$tag và mep-integration:$tag"
  docker build -q -f mep-core/Dockerfile -t "mep-core:$tag" . >/dev/null
  docker build -q -f mep-integration/Dockerfile -t "mep-integration:$tag" . >/dev/null
}

cmd="${1:-}"
case "$cmd" in
  build)
    build_images "${2:-staging}"
    ;;
  up)
    if ! docker image inspect "$MEP_CORE_IMAGE" >/dev/null 2>&1 || ! docker image inspect "$MEP_INTEGRATION_IMAGE" >/dev/null 2>&1; then
      build_images "$CORE_TAG"
    fi
    mkdir -p "$WORK_DIR"
    [ -s "$UPSTREAM_FILE" ] || printf 'server core-api-1:8180;\nserver core-api-2:8180;\n' > "$UPSTREAM_FILE"
    say "chạy compose (project $PROJECT; ảnh $MEP_CORE_IMAGE, $MEP_INTEGRATION_IMAGE)"
    compose up -d
    for s in postgres keycloak core-api-1 core-api-2 core-worker integration-gateway; do
      wait_healthy "$s"
      say "$s khỏe"
    done
    # nginx không có healthcheck trong ảnh: thử đường riêng của nó.
    curl -fsS "http://localhost:${STAGING_PORT}/nginx-health" >/dev/null || fail "nginx không trả lời ở cổng ${STAGING_PORT}"
    save_deployed
    say "staging chạy: API qua nginx http://localhost:${STAGING_PORT}, Keycloak http://localhost:${KEYCLOAK_PORT}"
    ;;
  status)
    for s in postgres keycloak core-api-1 core-api-2 core-worker integration-gateway; do
      printf '%-20s %s\n' "$s" "$(health_of "$s")"
    done
    echo "ảnh đang chạy: $MEP_CORE_IMAGE, $MEP_INTEGRATION_IMAGE"
    echo "nginx upstream:"; sed 's/^/  /' "$UPSTREAM_FILE" 2>/dev/null || true
    ;;
  down)
    compose down -v
    rm -f "$DEPLOYED_FILE" "$UPSTREAM_FILE"
    say "đã dọn project $PROJECT"
    ;;
  *)
    sed -n '2,10p' "${BASH_SOURCE[0]}"
    exit 2
    ;;
esac
