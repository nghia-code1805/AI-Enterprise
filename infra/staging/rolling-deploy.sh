#!/usr/bin/env bash
# Triển khai cuốn chiếu lên staging (ADR 0031): thay từng node core-api mà không để người dùng thấy lỗi.
#
#   bash infra/staging/rolling-deploy.sh <thẻ>      thẻ của ảnh đã dựng: `staging.sh build <thẻ>` tạo mep-core:<thẻ> và mep-integration:<thẻ>
#
# Với mỗi node (core-api-1 trước, vì node đầu tiên chạy Flyway; rồi core-api-2):
#   1. bỏ node khỏi danh sách upstream của nginx rồi `nginx -s reload` (reload êm: request đang chạy ở node đó được làm nốt);
#   2. đợi DRAIN_SECONDS cho request còn lại ở node xong (mặc định 5);
#   3. dừng node bằng SIGTERM: Spring chuyển readiness sang REFUSING_TRAFFIC và chờ request đang chạy tối đa 30 giây (ADR 0019);
#   4. tạo lại node bằng ảnh mới, chờ HEALTHCHECK (readiness) khỏe;
#   5. đưa node trở lại upstream.
# Sau đó tới core-worker rồi integration-gateway (hai dịch vụ này không có người dùng cuối đi qua).
# Node mới không khỏe thì hoàn tác node đó về ảnh cũ, đưa lại vào upstream rồi thoát lỗi: node còn lại vẫn phục vụ suốt thời gian đó.
#
# Ràng buộc: trong lúc cuốn chiếu, bản cũ và bản mới chạy cạnh nhau trên CÙNG một database, nên migration của bản mới phải tương thích
# ngược với bản cũ (thêm trước, xóa ở lần sau: CLAUDE.md, mục Flyway).
#
# Bản phát hành THÊM HANDLER OUTBOX CHO LOẠI SỰ KIỆN ĐÃ CÓ (ví dụ handler kế toán cho sự kiện đã phát hành trước, ADR 0033) phải
# chạy với STOP_WORKERS_FIRST=1: core-worker bản cũ bị dừng TRƯỚC khi thay node api, vì worker chỉ biết handler của chính nó và sẽ
# đặt DONE cho sự kiện mà handler mới chưa chạy. Trong lúc không có worker, sự kiện nằm PENDING và chạy khi worker mới lên (cuối).
#
# Biến: DRAIN_SECONDS (mặc định 5), HEALTH_TIMEOUT (mặc định 240), STOP_WORKERS_FIRST (1 = dừng worker cũ trước, mặc định 0).
set -euo pipefail
# shellcheck source=lib.sh
. "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

NEW_TAG="${1:-}"
[ -n "$NEW_TAG" ] || { sed -n '2,3p' "${BASH_SOURCE[0]}"; exit 2; }
DRAIN_SECONDS="${DRAIN_SECONDS:-5}"
HEALTH_TIMEOUT="${HEALTH_TIMEOUT:-240}"
STOP_WORKERS_FIRST="${STOP_WORKERS_FIRST:-0}"
OLD_CORE_TAG="$CORE_TAG"
OLD_GATEWAY_TAG="$GATEWAY_TAG"

docker image inspect "mep-core:$NEW_TAG" >/dev/null 2>&1 || fail "chưa có ảnh mep-core:$NEW_TAG (chạy: bash infra/staging/staging.sh build $NEW_TAG)"
docker image inspect "mep-integration:$NEW_TAG" >/dev/null 2>&1 || fail "chưa có ảnh mep-integration:$NEW_TAG"
for s in core-api-1 core-api-2; do
  [ "$(health_of $s)" = "healthy" ] || fail "$s chưa khỏe trước khi triển khai: không cuốn chiếu khi bộ đang lỗi (chạy: staging.sh status)"
done

say "cuốn chiếu $OLD_CORE_TAG -> $NEW_TAG"

if [ "$STOP_WORKERS_FIRST" = "1" ]; then
  say "[core-worker] dừng bản cũ trước khi thay api (STOP_WORKERS_FIRST=1: có handler mới cho loại sự kiện đã có)"
  compose stop -t 45 core-worker >/dev/null
fi

# Thay một node api: $1 tên node, $2 node còn lại (giữ trong upstream trong lúc thay).
replace_api_node() {
  local node="$1" other="$2"
  say "[$node] bỏ khỏi nginx, đợi ${DRAIN_SECONDS}s cho request đang chạy"
  set_upstream "$other"
  sleep "$DRAIN_SECONDS"
  say "[$node] dừng êm (SIGTERM, tối đa 45s)"
  compose stop -t 45 "$node" >/dev/null
  say "[$node] tạo lại bằng ảnh mep-core:$NEW_TAG"
  MEP_CORE_IMAGE="mep-core:$NEW_TAG" compose up -d --no-deps --force-recreate "$node" >/dev/null
  if ! wait_healthy_soft "$node" "$HEALTH_TIMEOUT"; then
    say "[$node] KHÔNG khỏe với $NEW_TAG: hoàn tác về mep-core:$OLD_CORE_TAG"
    compose logs --tail 30 "$node" >&2 || true
    MEP_CORE_IMAGE="mep-core:$OLD_CORE_TAG" compose up -d --no-deps --force-recreate "$node" >/dev/null
    wait_healthy "$node" "$HEALTH_TIMEOUT"
    set_upstream core-api-1 core-api-2
    if [ "$STOP_WORKERS_FIRST" = "1" ]; then
      say "[core-worker] chạy lại bản cũ mep-core:$OLD_CORE_TAG"
      MEP_CORE_IMAGE="mep-core:$OLD_CORE_TAG" compose up -d --no-deps --force-recreate core-worker >/dev/null
    fi
    fail "triển khai $NEW_TAG dừng ở $node; staging còn chạy $OLD_CORE_TAG ở mọi node đã hoàn tác"
  fi
  say "[$node] khỏe, đưa lại vào nginx"
  set_upstream "$node" "$other"
}

replace_api_node core-api-1 core-api-2
replace_api_node core-api-2 core-api-1
set_upstream core-api-1 core-api-2

say "[core-worker] thay (không có người dùng cuối; job đang chạy được chờ tối đa 30s)"
[ "$STOP_WORKERS_FIRST" = "1" ] || compose stop -t 45 core-worker >/dev/null
MEP_CORE_IMAGE="mep-core:$NEW_TAG" compose up -d --no-deps --force-recreate core-worker >/dev/null
wait_healthy core-worker "$HEALTH_TIMEOUT"

say "[integration-gateway] thay (một bản duy nhất: gateway ngừng trong lúc khởi động lại; người dùng không đi qua nó)"
compose stop -t 45 integration-gateway >/dev/null
MEP_INTEGRATION_IMAGE="mep-integration:$NEW_TAG" compose up -d --no-deps --force-recreate integration-gateway >/dev/null
wait_healthy integration-gateway "$HEALTH_TIMEOUT"

CORE_TAG="$NEW_TAG"
GATEWAY_TAG="$NEW_TAG"
save_deployed
say "xong: staging chạy mep-core:$NEW_TAG và mep-integration:$NEW_TAG (trước đó $OLD_CORE_TAG/$OLD_GATEWAY_TAG)"
