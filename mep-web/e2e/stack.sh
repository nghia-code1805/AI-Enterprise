#!/usr/bin/env bash
# Dựng stack thật cho e2e của giao diện (M7, ADR 0018): PostgreSQL + Keycloak + core-api + core-worker + integration-gateway (ảnh Docker dựng từ
# JAR; hóa đơn điện tử là bản giả lập) ở project compose riêng `mep-m7check`, rồi chạy Playwright trên bản build production.
#
# Chạy từ mep-web/:   bash e2e/stack.sh test     dựng, chạy `npx playwright test`, luôn dọn dẹp khi thoát
#                     bash e2e/stack.sh up       chỉ dựng và chờ sẵn sàng (để chạy `npx playwright test` nhiều lần; nhớ `down`)
#                     bash e2e/stack.sh down     dọn project mep-m7check (down -v, chỉ project này) và ảnh
#
# Điều kiện: JAR của lõi và gateway (từ gốc repo: ./mvnw -B package -DskipTests, JDK 21), bản build giao diện
# (npm run build ở mep-web/), Docker; Playwright đã cài (npx playwright install chromium).
#
# Chỉ đụng project `mep-m7check`: KHÔNG BAO GIỜ chạm project `mep` (dữ liệu dev). `down -v` chỉ xóa volume của project này.
#
# Biến môi trường (tùy chọn):
#   MEP_E2E_PORT_BASE=19000   cổng gốc: PostgreSQL +432, Keycloak +280, api +180, worker +181, cổng quản lý +182 và +183, gateway +190 và +191
#                             (máy chủ tĩnh luôn 4300)
#   MEP_E2E_KEEP_IMAGE=1      giữ ảnh mep-core:m7check và mep-integration:m7check sau khi dọn
#   MEP_E2E_WAIT_SECONDS=240  thời gian chờ Keycloak và core-api sẵn sàng
#   MEP_E2E_PRIME_LICENSE_KEY khóa PrimeUI (không bao giờ có mặc định; truyền qua môi trường, không log)

set -euo pipefail

# Git Bash đổi đường dẫn kiểu /opt/... trong đối số của chương trình Windows; tắt để docker nhận đúng chuỗi.
export MSYS_NO_PATHCONV=1
export MSYS2_ARG_CONV_EXCL='*'

WEB_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ROOT="$(cd "$WEB_DIR/.." && pwd)"
OUT_DIR="$WEB_DIR/e2e/.out"
MODE="${1:-test}"

PROJECT="mep-m7check"
if [ "$PROJECT" = "mep" ]; then
  echo "LỖI: project thử không được trùng project dev 'mep'." >&2
  exit 2
fi

BASE="${MEP_E2E_PORT_BASE:-19000}"
WEB_PORT=4300
export MEP_E2E_PORT_BASE="$BASE"
export POSTGRES_PORT=$((BASE + 432))
export KEYCLOAK_PORT=$((BASE + 280))
export MEP_API_PORT=$((BASE + 180))
export MEP_WORKER_PORT=$((BASE + 181))
export MEP_API_MANAGEMENT_PORT=$((BASE + 182))
export MEP_WORKER_MANAGEMENT_PORT=$((BASE + 183))
export MEP_GATEWAY_PORT=$((BASE + 190))
export MEP_GATEWAY_MANAGEMENT_PORT=$((BASE + 191))
export MEP_CORE_IMAGE="mep-core:m7check"
export MEP_INTEGRATION_IMAGE="mep-integration:m7check"
export MEP_E2E_API_URL="http://localhost:${MEP_API_PORT}"
export MEP_E2E_OIDC_AUTHORITY="http://localhost:${KEYCLOAK_PORT}/realms/mep"
WAIT="${MEP_E2E_WAIT_SECONDS:-240}"

STARTED_AT=$(date +%s)
STEP=0
STATS_PID=""
step() {
  STEP=$((STEP + 1))
  echo
  echo "=== [$STEP] $* ($(($(date +%s) - STARTED_AT))s) ==="
}
fail() {
  echo "THẤT BẠI: $*" >&2
  exit 1
}

compose() {
  (cd "$ROOT" && docker compose -p "$PROJECT" -f docker-compose.yml -f mep-web/e2e/compose.e2e.yml --profile app "$@")
}

port_busy() { (exec 3<>"/dev/tcp/127.0.0.1/$1") 2>/dev/null; }

remove_stack() {
  compose down -v --remove-orphans >/dev/null 2>&1 || true
  if [ "${MEP_E2E_KEEP_IMAGE:-}" != "1" ]; then
    docker image rm "$MEP_CORE_IMAGE" "$MEP_INTEGRATION_IMAGE" >/dev/null 2>&1 || true
  fi
}

collect_diagnostics() {
  mkdir -p "$OUT_DIR"
  compose ps -a >"$OUT_DIR/compose-ps.txt" 2>&1 || true
  for svc in postgres keycloak core-api core-worker integration-gateway; do
    compose logs --no-color --tail 500 "$svc" >"$OUT_DIR/$svc.log" 2>&1 || true
  done
  echo "Log chẩn đoán ở $OUT_DIR (compose-ps.txt, postgres.log, keycloak.log, core-api.log, core-worker.log, integration-gateway.log)" >&2
}

# Chờ readiness UP của một ứng dụng ở cổng quản lý (qua cổng loopback đã publish), tối đa $WAIT giây. $1 tên, $2 cổng.
wait_ready() {
  deadline=$(($(date +%s) + WAIT))
  url="http://127.0.0.1:$2/actuator/health/readiness"
  body=""
  while [ "$(date +%s)" -lt "$deadline" ]; do
    body=$(curl -s --max-time 5 "$url" || true)
    case "$body" in
      *'"status":"UP"'*) echo "$1: readiness UP ($url)"; return 0 ;;
    esac
    sleep 3
  done
  fail "$1 không sẵn sàng sau ${WAIT}s ($url, lần cuối: ${body:-không trả lời})"
}

# Chờ Keycloak healthy theo HEALTHCHECK của docker-compose.yml, tối đa $WAIT giây.
wait_keycloak() {
  cid=$(compose ps -q keycloak)
  [ -n "$cid" ] || fail "không thấy container keycloak"
  deadline=$(($(date +%s) + WAIT))
  status=""
  while [ "$(date +%s)" -lt "$deadline" ]; do
    status=$(docker inspect --format '{{.State.Health.Status}}' "$cid" 2>/dev/null || true)
    if [ "$status" = "healthy" ]; then
      echo "keycloak: healthy"
      return 0
    fi
    sleep 3
  done
  fail "keycloak không healthy sau ${WAIT}s (trạng thái cuối: ${status:-không rõ})"
}

check_tools() {
  docker info >/dev/null 2>&1 || fail "Docker chưa chạy (docker info lỗi)"
  command -v curl >/dev/null 2>&1 || fail "cần curl"
  # JAR (Dockerfile COPY mep-core/target/mep-core-*.jar) và bản build giao diện phải có sẵn: script này không dựng chúng.
  for module in mep-core mep-integration; do
    jars=$(ls "$ROOT/$module/target/$module"-*.jar 2>/dev/null | grep -vc '\.original$' || true)
    [ "$jars" = "1" ] || fail "cần đúng một JAR $module/target/$module-*.jar (đang có $jars). Dựng bằng JDK 21 từ gốc repo: ./mvnw -B package -DskipTests"
  done
  [ -f "$WEB_DIR/dist/mep-web/browser/index.html" ] \
    || fail "chưa có dist/mep-web/browser/index.html. Dựng bằng: (cd mep-web && npm run build)"
  [ ! -e "$WEB_DIR/dist/mep-web/browser/config.local.json" ] \
    || fail "bản build có config.local.json (khóa PrimeUI cục bộ): dựng lại bằng npm run build (production không đưa file đó vào)"
}

check_ports() {
  for p in "$POSTGRES_PORT" "$KEYCLOAK_PORT" "$MEP_API_PORT" "$MEP_WORKER_PORT" "$MEP_API_MANAGEMENT_PORT" \
    "$MEP_WORKER_MANAGEMENT_PORT" "$MEP_GATEWAY_PORT" "$MEP_GATEWAY_MANAGEMENT_PORT" "$WEB_PORT"; do
    if port_busy "$p"; then
      fail "cổng $p đang có chương trình khác dùng; đổi MEP_E2E_PORT_BASE (riêng cổng $WEB_PORT cố định: đóng chương trình đang giữ nó)"
    fi
  done
}

start_stack() {
  step "Dựng ảnh $MEP_CORE_IMAGE và $MEP_INTEGRATION_IMAGE từ JAR"
  (cd "$ROOT" && docker build -f mep-core/Dockerfile -t "$MEP_CORE_IMAGE" .)
  (cd "$ROOT" && docker build -f mep-integration/Dockerfile -t "$MEP_INTEGRATION_IMAGE" .)

  step "Chạy PostgreSQL + Keycloak + core-api + core-worker + integration-gateway (project $PROJECT, volume mới)"
  # core-worker tạo vai trò mẫu của doanh nghiệp (job mỗi phút) và gửi việc phát hành hóa đơn sang gateway; compose chỉ bật nó khi core-api đã migrate xong và healthy.
  compose up -d postgres keycloak core-api core-worker integration-gateway

  # Mọi cổng publish phải bind loopback (Keycloak dev có admin/admin, cổng quản lý không có token).
  for pair in "postgres 5432" "keycloak 8080" "core-api 8180" "core-api 8182" "core-worker 8181" "core-worker 8183" \
    "integration-gateway 8190" "integration-gateway 8191"; do
    set -- $pair
    mapped=$(compose port "$1" "$2" | head -n1)
    case "$mapped" in
      127.0.0.1:*) echo "OK  $1:$2 publish tại $mapped" ;;
      *) fail "$1:$2 publish tại '${mapped:-không có}', phải bind 127.0.0.1" ;;
    esac
  done

  step "Chờ Keycloak, core-api và integration-gateway sẵn sàng"
  wait_keycloak
  wait_ready core-api "$MEP_API_MANAGEMENT_PORT"
  wait_ready integration-gateway "$MEP_GATEWAY_MANAGEMENT_PORT"
}

case "$MODE" in
  down)
    echo "--- Dọn project $PROJECT (down -v, chỉ project này) ---"
    remove_stack
    exit 0
    ;;
  up)
    check_tools
    compose down -v --remove-orphans >/dev/null 2>&1 || true
    check_ports
    start_stack
    echo
    echo "Stack sẵn sàng. Chạy: MEP_E2E_API_URL=$MEP_E2E_API_URL MEP_E2E_OIDC_AUTHORITY=$MEP_E2E_OIDC_AUTHORITY npx playwright test"
    echo "Dọn bằng: bash e2e/stack.sh down"
    exit 0
    ;;
  test) ;;
  *) fail "dùng: bash e2e/stack.sh up|down|test" ;;
esac

cleanup() {
  code=$?
  [ -z "$STATS_PID" ] || kill "$STATS_PID" >/dev/null 2>&1 || true
  if [ "$code" -ne 0 ]; then
    echo >&2
    echo "e2e thất bại (mã $code), thu log chẩn đoán trước khi dọn." >&2
    collect_diagnostics
  fi
  echo
  echo "--- Dọn project $PROJECT (down -v, chỉ project này) ---"
  remove_stack
  if [ "$code" -eq 0 ]; then
    echo "E2E OK ($(($(date +%s) - STARTED_AT))s)"
  fi
}
trap cleanup EXIT

step "Kiểm tra công cụ và cổng trống"
check_tools
# Còn sót từ lần chạy hỏng trước: dọn sạch trước khi bắt đầu (chỉ project này), rồi mới kiểm cổng.
compose down -v --remove-orphans >/dev/null 2>&1 || true
check_ports
rm -rf "$OUT_DIR"
mkdir -p "$OUT_DIR"

start_stack

# Đo bộ nhớ các container mỗi 10 giây trong lúc chạy (để ghi RAM lớn nhất).
(
  while true; do
    echo "--- $(date +%H:%M:%S)"
    ids=$(compose ps -q 2>/dev/null || true)
    # `docker stats` không đối số liệt kê MỌI container đang chạy (kể cả của project dev): chỉ gọi khi có id của project này.
    [ -z "$ids" ] || docker stats --no-stream --format '{{.Name}} {{.MemUsage}}' $ids 2>/dev/null || true
    sleep 10
  done
) >"$OUT_DIR/docker-stats.log" 2>&1 &
STATS_PID=$!

step "Chạy Playwright (bản build production ở http://localhost:$WEB_PORT)"
cd "$WEB_DIR"
npx playwright test
echo
echo "--- Bộ nhớ container sau khi chạy ---"
ids=$(compose ps -q || true)
[ -z "$ids" ] || docker stats --no-stream --format 'table {{.Name}}\t{{.MemUsage}}\t{{.MemPerc}}' $ids || true
