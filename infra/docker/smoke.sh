#!/usr/bin/env bash
# Kiểm khói đường Docker (M6, ADR 0019): dựng JAR, dựng hai ảnh, chạy cả bộ bằng docker compose (profile app) ở một project
# riêng, rồi kiểm health, đăng nhập bằng Keycloak thật và gọi /api/me.
#
# Chạy: bash infra/docker/smoke.sh        (Git Bash trên Windows và Linux/CI đều được; cần Docker và JDK 21)
#
# Chỉ đụng project compose `mep-m6check` (volume, mạng, container riêng, cổng khác mặc định): KHÔNG BAO GIỜ chạm project `mep`
# là dữ liệu dev. Dọn dẹp luôn chạy khi thoát (kể cả khi lỗi): `down -v` của đúng project này.
#
# Biến môi trường (tùy chọn):
#   MEP_SMOKE_SKIP_PACKAGE=1   bỏ bước `mvnw package` (dùng lại JAR đã dựng ở mep-core/target và mep-integration/target)
#   MEP_SMOKE_KEEP_IMAGES=1    giữ lại hai ảnh mep-core:m6check và mep-integration:m6check sau khi chạy
#   MEP_SMOKE_PORT_BASE=18000  cổng gốc: các cổng của project thử là gốc + 280 (Keycloak), +180 (api), +181, +182, +183, +190, +191
#                              (gateway), +432 (PostgreSQL); đổi khi trùng cổng đang dùng

set -euo pipefail

# Git Bash đổi đường dẫn kiểu /opt/... trong đối số của chương trình Windows; tắt để các lệnh docker nhận đúng chuỗi.
export MSYS_NO_PATHCONV=1
export MSYS2_ARG_CONV_EXCL='*'

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT"

PROJECT="mep-m6check"
if [ "$PROJECT" = "mep" ]; then
  echo "LỖI: project thử không được trùng project dev 'mep'." >&2
  exit 2
fi

BASE="${MEP_SMOKE_PORT_BASE:-18000}"
export POSTGRES_PORT=$((BASE + 432))
export KEYCLOAK_PORT=$((BASE + 280))
export MEP_API_PORT=$((BASE + 180))
export MEP_WORKER_PORT=$((BASE + 181))
export MEP_API_MANAGEMENT_PORT=$((BASE + 182))
export MEP_WORKER_MANAGEMENT_PORT=$((BASE + 183))
export MEP_GATEWAY_PORT=$((BASE + 190))
export MEP_GATEWAY_MANAGEMENT_PORT=$((BASE + 191))
export MEP_CORE_IMAGE="mep-core:m6check"
export MEP_INTEGRATION_IMAGE="mep-integration:m6check"

# Tenant của sales.a ở realm dev (infra/keycloak/realm-mep.json) và mật khẩu của người dùng mẫu (chỉ dev/test).
EXPECTED_TENANT="0193a000-0000-7000-8000-00000000000a"
SMOKE_USER="sales.a"
SMOKE_PASSWORD="sales.a"

STARTED_AT=$(date +%s)
STEP=0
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
  docker compose -p "$PROJECT" -f docker-compose.yml -f infra/docker/compose.smoke.yml --profile app "$@"
}

dump_diagnostics() {
  echo "--- docker compose ps ---" >&2
  compose ps -a >&2 || true
  for svc in postgres keycloak core-api core-worker integration-gateway; do
    echo "--- log $svc (80 dòng cuối) ---" >&2
    compose logs --no-color --tail 80 "$svc" >&2 || true
  done
}

cleanup() {
  code=$?
  if [ "$code" -ne 0 ]; then
    echo >&2
    echo "Smoke thất bại (mã $code), thu log chẩn đoán trước khi dọn." >&2
    dump_diagnostics
  fi
  echo
  echo "--- Dọn dẹp project $PROJECT (down -v, chỉ project này) ---"
  compose down -v --remove-orphans >/dev/null 2>&1 || true
  if [ "${MEP_SMOKE_KEEP_IMAGES:-}" != "1" ]; then
    docker image rm "$MEP_CORE_IMAGE" "$MEP_INTEGRATION_IMAGE" >/dev/null 2>&1 || true
  fi
  if [ "$code" -eq 0 ]; then
    echo "SMOKE OK ($(($(date +%s) - STARTED_AT))s)"
  fi
}
trap cleanup EXIT

# Đường dẫn cho Node: Git Bash cần dạng C:/..., nơi khác giữ nguyên.
node_path() { if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else printf '%s' "$1"; fi; }

http_code() { curl -s -o /dev/null -w '%{http_code}' --max-time 10 "$@" || true; }

# Chờ readiness UP của một dịch vụ ở cổng quản lý (nối qua cổng loopback đã publish), tối đa $3 giây.
wait_readiness() {
  name="$1"
  port="$2"
  timeout="$3"
  deadline=$(($(date +%s) + timeout))
  url="http://127.0.0.1:${port}/actuator/health/readiness"
  while [ "$(date +%s)" -lt "$deadline" ]; do
    body=$(curl -s --max-time 5 "$url" || true)
    case "$body" in
      *'"status":"UP"'*) echo "$name: readiness UP ($url)"; return 0 ;;
    esac
    sleep 3
  done
  fail "$name không sẵn sàng sau ${timeout}s ($url, lần cuối: ${body:-không trả lời})"
}

assert_eq() { # tên, thực tế, mong đợi
  [ "$2" = "$3" ] || fail "$1: được '$2', cần '$3'"
  echo "OK  $1 = $3"
}

# ---------------------------------------------------------------------------------------------------------------------
step "Kiểm tra công cụ (JDK 21, Docker, cổng trống)"
JAVA_BIN="java"
[ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ] && JAVA_BIN="$JAVA_HOME/bin/java"
JAVA_MAJOR=$("$JAVA_BIN" -version 2>&1 | sed -n '1s/.*version "\([0-9]*\).*/\1/p')
[ "$JAVA_MAJOR" = "21" ] || fail "cần JDK 21 (JAVA_HOME hoặc PATH), đang là '${JAVA_MAJOR:-không có java}'"
docker info >/dev/null 2>&1 || fail "Docker chưa chạy (docker info lỗi)"

# Còn sót từ lần chạy hỏng trước: dọn sạch trước khi bắt đầu (chỉ project này), rồi mới kiểm cổng.
compose down -v --remove-orphans >/dev/null 2>&1 || true

for p in "$POSTGRES_PORT" "$KEYCLOAK_PORT" "$MEP_API_PORT" "$MEP_WORKER_PORT" "$MEP_API_MANAGEMENT_PORT" \
  "$MEP_WORKER_MANAGEMENT_PORT" "$MEP_GATEWAY_PORT" "$MEP_GATEWAY_MANAGEMENT_PORT"; do
  if (exec 3<>"/dev/tcp/127.0.0.1/$p") 2>/dev/null; then
    fail "cổng $p đang có chương trình khác dùng; đổi MEP_SMOKE_PORT_BASE"
  fi
done

# ---------------------------------------------------------------------------------------------------------------------
if [ "${MEP_SMOKE_SKIP_PACKAGE:-}" = "1" ]; then
  step "Bỏ qua mvnw package (MEP_SMOKE_SKIP_PACKAGE=1), dùng JAR có sẵn"
else
  step "Dựng JAR: ./mvnw -B package -DskipTests"
  # Maven wrapper cần Git Bash đổi đường dẫn như thường (classpath dạng /c/... sang C:\...): bỏ hai biến tắt đổi ở đầu script.
  env -u MSYS_NO_PATHCONV -u MSYS2_ARG_CONV_EXCL sh ./mvnw -B -ntp package -DskipTests
fi

# JAR chạy thật không chứa mã đo tải hay chứng từ mẫu (chỉ ở classpath test).
for jar in mep-core/target/mep-core-*.jar mep-integration/target/mep-integration-*.jar; do
  case "$jar" in *.original) continue ;; esac
  [ -f "$jar" ] || fail "không thấy $jar (chạy lại không đặt MEP_SMOKE_SKIP_PACKAGE)"
  if "${JAVA_BIN%java}jar" tf "$jar" | grep -Ei 'testsupport|SampleVoucher|/perf/' >/dev/null; then
    fail "$jar chứa mã của classpath test (testsupport/SampleVoucher/perf)"
  fi
  echo "OK  $jar không chứa testsupport/SampleVoucher"
done

# ---------------------------------------------------------------------------------------------------------------------
step "Dựng ảnh Docker"
docker build -f mep-core/Dockerfile -t "$MEP_CORE_IMAGE" .
docker build -f mep-integration/Dockerfile -t "$MEP_INTEGRATION_IMAGE" .

# ---------------------------------------------------------------------------------------------------------------------
step "Chạy docker compose --profile app (project $PROJECT)"
compose up -d

# Mọi cổng publish ra máy chủ phải bind loopback: cổng quản lý không có token, Keycloak dev có admin/admin.
for pair in "postgres 5432" "keycloak 8080" "core-api 8180" "core-api 8182" "core-worker 8181" "core-worker 8183" \
  "integration-gateway 8190" "integration-gateway 8191"; do
  set -- $pair
  mapped=$(compose port "$1" "$2" | head -n1)
  case "$mapped" in
    127.0.0.1:*) echo "OK  $1:$2 publish tại $mapped" ;;
    *) fail "$1:$2 publish tại '${mapped:-không có}', phải bind 127.0.0.1" ;;
  esac
done

step "Chờ readiness trên cổng quản lý"
wait_readiness core-api "$MEP_API_MANAGEMENT_PORT" 420
wait_readiness core-worker "$MEP_WORKER_MANAGEMENT_PORT" 240
wait_readiness integration-gateway "$MEP_GATEWAY_MANAGEMENT_PORT" 240

step "HEALTHCHECK của ảnh báo healthy, chạy không phải root"
for svc in keycloak core-api core-worker integration-gateway; do
  cid=$(compose ps -q "$svc")
  # Keycloak (healthcheck ở docker-compose.yml) khởi động chậm hơn ba ứng dụng; ứng dụng không cần nó lúc khởi động nên không chờ nó.
  deadline=$(($(date +%s) + 240))
  status=""
  while [ "$(date +%s)" -lt "$deadline" ]; do
    status=$(docker inspect --format '{{.State.Health.Status}}' "$cid")
    [ "$status" = "healthy" ] && break
    sleep 3
  done
  assert_eq "$svc HEALTHCHECK" "$status" "healthy"
  uid=$(compose exec -T "$svc" id -u | tr -d '\r')
  [ "$uid" != "0" ] || fail "$svc chạy bằng root"
  echo "OK  $svc chạy bằng uid $uid"
done

# ---------------------------------------------------------------------------------------------------------------------
step "Lấy token $SMOKE_USER từ Keycloak (cổng $KEYCLOAK_PORT) và gọi /api/me"
TOKEN_URL="http://127.0.0.1:${KEYCLOAK_PORT}/realms/mep/protocol/openid-connect/token"
token_response=$(curl -fsS --max-time 20 -d grant_type=password -d client_id=mep-dev-cli \
  -d "username=$SMOKE_USER" -d "password=$SMOKE_PASSWORD" "$TOKEN_URL") || fail "không lấy được token từ $TOKEN_URL"
ACCESS_TOKEN=$(printf '%s' "$token_response" | sed -n 's/.*"access_token":"\([^"]*\)".*/\1/p')
[ -n "$ACCESS_TOKEN" ] || fail "phản hồi token không có access_token"

# iss trong token phải là URL công khai (localhost) dù ta gọi Keycloak bằng 127.0.0.1: KC_HOSTNAME cố định iss.
payload=$(printf '%s' "$ACCESS_TOKEN" | cut -d. -f2 | tr '_-' '/+')
case $((${#payload} % 4)) in 2) payload="${payload}==" ;; 3) payload="${payload}=" ;; esac
iss=$(printf '%s' "$payload" | base64 -d 2>/dev/null | sed -n 's/.*"iss":"\([^"]*\)".*/\1/p')
assert_eq "iss của token" "$iss" "http://localhost:${KEYCLOAK_PORT}/realms/mep"

me=$(curl -sS --max-time 20 -w '\n%{http_code}' -H "Authorization: Bearer $ACCESS_TOKEN" \
  "http://127.0.0.1:${MEP_API_PORT}/api/me") || fail "gọi /api/me lỗi kết nối"
me_code=$(printf '%s' "$me" | tail -n1)
me_body=$(printf '%s' "$me" | sed '$d')
assert_eq "GET /api/me" "$me_code" "200"
me_tenant=$(printf '%s' "$me_body" | sed -n 's/.*"tenantId":"\([^"]*\)".*/\1/p')
assert_eq "tenantId của /api/me" "$me_tenant" "$EXPECTED_TENANT"

step "Đối chứng âm (không tốn thêm gì)"
assert_eq "/api/me không token (cổng ứng dụng)" "$(http_code "http://127.0.0.1:${MEP_API_PORT}/api/me")" "401"
assert_eq "/actuator/health trên cổng ứng dụng của core-api" \
  "$(http_code "http://127.0.0.1:${MEP_API_PORT}/actuator/health")" "404"
assert_eq "/actuator/prometheus trên cổng ứng dụng của core-api (cần token)" \
  "$(http_code "http://127.0.0.1:${MEP_API_PORT}/actuator/prometheus")" "401"
assert_eq "/api/me trên cổng quản lý của core-api" \
  "$(http_code -H "Authorization: Bearer $ACCESS_TOKEN" "http://127.0.0.1:${MEP_API_MANAGEMENT_PORT}/api/me")" "404"
assert_eq "/actuator/prometheus trên cổng quản lý của core-api" \
  "$(http_code "http://127.0.0.1:${MEP_API_MANAGEMENT_PORT}/actuator/prometheus")" "200"
assert_eq "/actuator/prometheus trên cổng ứng dụng của gateway" \
  "$(http_code "http://127.0.0.1:${MEP_GATEWAY_PORT}/actuator/prometheus")" "403"

# ---------------------------------------------------------------------------------------------------------------------
# Đường duy nhất chạy đủ core-worker -> (token mep-core-worker) -> gateway -> (token mep-integration) -> core-api (ADR 0049).
step "Vòng bán đầu–cuối có hóa đơn điện tử (2-4 phút)"
command -v node >/dev/null 2>&1 || fail "cần Node (mep-web/.nvmrc) để chạy infra/docker/sales-einvoice-e2e.mjs"
DEVICE_KEY_FILE="$(mktemp)"
API_URL="http://127.0.0.1:${MEP_API_PORT}" KEYCLOAK_URL="http://127.0.0.1:${KEYCLOAK_PORT}" \
  GATEWAY_URL="http://127.0.0.1:${MEP_GATEWAY_PORT}" DEVICE_KEY_FILE="$(node_path "$DEVICE_KEY_FILE")" \
  node infra/docker/sales-einvoice-e2e.mjs || fail "vòng bán đầu–cuối lỗi"

# ---------------------------------------------------------------------------------------------------------------------
step "Log của core-api là JSON một dòng có traceId"
# Request mang token thiếu audience mep-core bị lõi từ chối, dòng DEBUG của bộ kiểm audience (compose.smoke.yml bật mức DEBUG cho
# riêng gói security) nằm trong request nên có traceId. Token của client admin-cli (có sẵn ở mọi realm) không có audience mep-core.
admin_cli_token=$(curl -fsS --max-time 20 -d grant_type=password -d client_id=admin-cli \
  -d "username=$SMOKE_USER" -d "password=$SMOKE_PASSWORD" "$TOKEN_URL" |
  sed -n 's/.*"access_token":"\([^"]*\)".*/\1/p') || admin_cli_token=""
[ -n "$admin_cli_token" ] || fail "không lấy được token của client admin-cli để tạo một dòng log trong request"
assert_eq "token sai audience bị từ chối" \
  "$(http_code -H "Authorization: Bearer $admin_cli_token" "http://127.0.0.1:${MEP_API_PORT}/api/me")" "401"

api_log=$(compose logs --no-color --no-log-prefix core-api)
json_lines=$(printf '%s\n' "$api_log" | grep -c '^{"@timestamp"' || true)
[ "$json_lines" -gt 0 ] || fail "log của core-api không có dòng JSON ECS nào"
echo "OK  core-api có $json_lines dòng JSON ECS"
trace_line=$(printf '%s\n' "$api_log" | grep '^{"@timestamp"' | grep -m1 -E '"traceId":"[0-9a-f]{32}"' || true)
[ -n "$trace_line" ] || fail "không có dòng log JSON nào của core-api mang traceId (32 hex)"
echo "OK  có dòng JSON mang traceId: ${trace_line:0:200}"
non_json=$(printf '%s\n' "$api_log" | grep -v '^{' | grep -c . || true)
echo "    (dòng không phải JSON trong log core-api: $non_json; banner khởi động của JVM nếu có)"

# ---------------------------------------------------------------------------------------------------------------------
step "Lõi tắt giữa chừng: máy chấm công giữ lượt quẹt và gửi lại (ADR 0062)"
DEVICE_KEY=$(cat "$DEVICE_KEY_FILE")
rm -f "$DEVICE_KEY_FILE"
[ -n "$DEVICE_KEY" ] || fail "kịch bản đầu cuối không để lại khóa máy"
PUNCH="{\"punches\":[{\"cardNo\":\"SMOKE-CARD\",\"punchedAt\":\"$(date -u +%Y-%m-%dT%H:%M:%SZ)\"}]}"
punch() { # định dạng curl -w
  curl -s --max-time 30 -o - -w "$1" -H 'Content-Type: application/json' -H "X-Device-Key: $DEVICE_KEY" -d "$PUNCH" \
    "http://127.0.0.1:${MEP_GATEWAY_PORT}/api/timeclock/punches" || true
}
compose stop core-api >/dev/null
down=$(punch ' %{http_code}')
assert_eq "gateway khi lõi tắt" "${down##* }" "503"
compose start core-api >/dev/null
wait_readiness core-api "$MEP_API_MANAGEMENT_PORT" 240
assert_eq "gửi lại sau khi lõi chạy" "$(punch '')" '{"accepted":1,"duplicates":0,"rejected":0}'
assert_eq "gửi thêm lần nữa" "$(punch '')" '{"accepted":0,"duplicates":1,"rejected":0}'
if compose logs --no-color core-api integration-gateway | grep -F -e "$DEVICE_KEY" -e SMOKE-CARD -e Rk1SMAEC >/dev/null; then
  fail "log của lõi hoặc gateway mang khóa máy, mã thẻ hoặc dữ liệu sinh trắc"
fi
echo "OK  log không có khóa máy, mã thẻ hay dữ liệu sinh trắc"

# ---------------------------------------------------------------------------------------------------------------------
step "Số liệu bộ nhớ (thông tin)"
docker stats --no-stream --format 'table {{.Name}}\t{{.MemUsage}}\t{{.MemPerc}}\t{{.CPUPerc}}' \
  $(compose ps -q) || true

exit 0
