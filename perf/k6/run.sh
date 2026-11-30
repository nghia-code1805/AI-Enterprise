#!/usr/bin/env bash
# Chạy một kịch bản k6 bằng Docker (ảnh grafana/k6, ghim phiên bản). Dùng được ở Git Bash (Windows) và Linux/macOS.
#
#   perf/k6/run.sh <updates|voucher-flow|all> [BASE_URL]
#
# BASE_URL là địa chỉ cổng ứng dụng của lõi NHÌN TỪ BÊN TRONG container k6 (mặc định http://host.docker.internal:8180: ứng dụng chạy trên máy
# chủ, k6 trong Docker). Biến môi trường (đều tùy chọn): KEYCLOAK_URL (mặc định http://host.docker.internal:8280), VUS (500), DURATION (5m),
# RATE (5 chứng từ/giây), PRE_ALLOCATED_VUS (20), MAX_VUS (200), TENANTS (A,B), K6_IMAGE, K6_OUT_JSON=1 (ghi thêm toàn bộ điểm đo, rất lớn).
# Kết quả: tóm tắt in ra màn hình và ghi perf/k6/results/<thời điểm>-<kịch bản>.json (thư mục git-ignored). Mã thoát 99 là có ngưỡng bị vượt.
set -euo pipefail

SCENARIO="${1:-}"
case "$SCENARIO" in
  updates) SCRIPT="updates.js" ;;
  voucher-flow) SCRIPT="voucher-flow.js" ;;
  all) SCRIPT="all.js" ;;
  *)
    echo "Cách dùng: $0 <updates|voucher-flow|all> [BASE_URL]" >&2
    exit 2
    ;;
esac

K6_IMAGE="${K6_IMAGE:-grafana/k6:1.4.0}"
BASE_URL="${2:-${BASE_URL:-http://host.docker.internal:8180}}"
KEYCLOAK_URL="${KEYCLOAK_URL:-http://host.docker.internal:8280}"

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# Docker Desktop trên Windows cần đường dẫn kiểu Windows cho -v (pwd -W của Git Bash); nơi khác dùng pwd thường.
HOST_DIR="$( (cd "$DIR" && pwd -W) 2>/dev/null || echo "$DIR")"
mkdir -p "$DIR/results"
STAMP="$(date +%Y%m%d-%H%M%S)"
SUMMARY="results/${STAMP}-${SCENARIO}.json"

DOCKER_ARGS=(run --rm -i
  --add-host=host.docker.internal:host-gateway
  -v "$HOST_DIR:/work"
  -w /work
  -e "BASE_URL=$BASE_URL"
  -e "KEYCLOAK_URL=$KEYCLOAK_URL")
for var in VUS DURATION RATE PRE_ALLOCATED_VUS MAX_VUS TENANTS KEYCLOAK_REALM KEYCLOAK_CLIENT_ID; do
  if [ -n "${!var:-}" ]; then
    DOCKER_ARGS+=(-e "$var=${!var}")
  fi
done
# Trên Linux, ghi file kết quả bằng người dùng hiện tại thay vì root.
if [ "$(uname -s)" = "Linux" ]; then
  DOCKER_ARGS+=(--user "$(id -u):$(id -g)")
fi

K6_ARGS=(run
  --summary-export "$SUMMARY"
  --summary-trend-stats "avg,min,med,max,p(90),p(95),p(99)")
if [ "${K6_OUT_JSON:-0}" = "1" ]; then
  K6_ARGS+=(--out "json=results/${STAMP}-${SCENARIO}.points.json")
fi
K6_ARGS+=("$SCRIPT")

echo "k6: kịch bản=$SCENARIO lõi=$BASE_URL keycloak=$KEYCLOAK_URL ảnh=$K6_IMAGE"
set +e
# MSYS_NO_PATHCONV: Git Bash không được đổi /work thành đường dẫn Windows.
MSYS_NO_PATHCONV=1 docker "${DOCKER_ARGS[@]}" "$K6_IMAGE" "${K6_ARGS[@]}"
STATUS=$?
set -e
echo "k6: mã thoát $STATUS (99 = có ngưỡng bị vượt); tóm tắt: $DIR/$SUMMARY"
exit "$STATUS"
