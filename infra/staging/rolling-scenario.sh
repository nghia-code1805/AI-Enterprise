#!/usr/bin/env bash
# Kịch bản "triển khai lại không làm gián đoạn người dùng" (ADR 0031, cổng của GĐ 0):
# chạy tải liên tục qua nginx trong lúc `rolling-deploy.sh` thay từng node, rồi đếm request lỗi.
#
#   bash infra/staging/rolling-scenario.sh [thẻ mới]      mặc định thẻ `roll1` (dựng từ cùng mã nguồn bằng staging.sh build roll1)
#
# Tải: READERS luồng đọc (`GET /api/me`, `GET /api/uoms`, có quyền người dùng thật của Keycloak) cộng một luồng ghi
# (`POST /api/uoms` với `Idempotency-Key` mới mỗi lần; lỗi thì gửi lại đúng khóa đó một lần, như `IdempotentCommand` của giao diện).
# Đạt khi: 0 request đọc lỗi, 0 lần ghi thất bại sau thử lại, và số đơn vị tính trong database bằng số lần ghi thành công
# (không mất, không nhân đôi). Số lần ghi phải thử lại ở lần đầu được báo riêng (kỳ vọng 0 với node đã rút khỏi nginx trước khi dừng).
#
# Giới hạn trung thực (xem docs/ops/trien-khai.md): một máy, tải nhẹ (vài chục request/giây), cùng mã nguồn nên chưa kiểm
# migration; không thay thế thử nghiệm trên hạ tầng thật.
set -euo pipefail
# shellcheck source=lib.sh
. "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

NEW_TAG="${1:-roll1}"
READERS="${READERS:-3}"
OUT="$WORK_DIR/scenario"
rm -rf "$OUT"; mkdir -p "$OUT"
URL="http://localhost:${STAGING_PORT}"

[ "$(health_of core-api-1)" = "healthy" ] || fail "staging chưa chạy (bash infra/staging/staging.sh up)"
docker image inspect "mep-core:$NEW_TAG" >/dev/null 2>&1 || {
  say "dựng ảnh thẻ $NEW_TAG từ cùng mã nguồn"
  MEP_STAGING_SKIP_PACKAGE="${MEP_STAGING_SKIP_PACKAGE:-1}" bash "$STAGING_DIR/staging.sh" build "$NEW_TAG"
}

STOP="$OUT/stop"
RUN_ID="$(date +%s)"

# curl của Windows có thể thoát mã 23 (không ghi được vào /dev/null) dù đã nhận phản hồi: bỏ qua mã thoát; `%{http_code}` tự in 000 khi không kết nối được.
# Luồng đọc: mỗi dòng "<mã http>" ở reader-N.log; token làm mới mỗi 60 giây (hạn token 300 giây).
reader() {
  local n="$1" tok="" got=0 now
  while [ ! -e "$STOP" ]; do
    now=$(date +%s)
    if [ -z "$tok" ] || [ $((now - got)) -ge 60 ]; then tok="$(token_for sales.a || true)"; got=$now; fi
    local path="/api/me"; [ $((RANDOM % 2)) -eq 0 ] && path="/api/uoms?size=5"
    # sales.a không có quyền đọc đơn vị tính: dùng admin.a cho đường đó.
    if [ "$path" != "/api/me" ]; then
      [ -n "${atok:-}" ] && [ $((now - agot)) -lt 60 ] || { atok="$(token_for admin.a || true)"; agot=$now; }
      curl -s -o /dev/null -w '%{http_code}\n' -m 30 -H "Authorization: Bearer $atok" "$URL$path" >> "$OUT/reader-$n.log" || true
    else
      curl -s -o /dev/null -w '%{http_code}\n' -m 30 -H "Authorization: Bearer $tok" "$URL$path" >> "$OUT/reader-$n.log" || true
    fi
    sleep 0.1
  done
}

# Luồng ghi: "<mã lần 1> <mã lần 2 hoặc ->  <mã đơn vị tính>" ở writer.log.
writer() {
  local tok="" got=0 now i=0 code key c1 c2
  while [ ! -e "$STOP" ]; do
    now=$(date +%s)
    if [ -z "$tok" ] || [ $((now - got)) -ge 60 ]; then tok="$(token_for admin.a || true)"; got=$now; fi
    i=$((i + 1)); code="RD${RUN_ID}-${i}"; key="rd-${RUN_ID}-${i}"
    post() {
      curl -s -o /dev/null -w '%{http_code}' -m 30 -X POST "$URL/api/uoms" -H "Authorization: Bearer $tok" \
        -H "Idempotency-Key: $key" -H 'Content-Type: application/json' \
        -d "{\"code\":\"$code\",\"name\":\"Kịch bản cuốn chiếu $i\",\"decimals\":0}" || true
    }
    c1="$(post)"; c2="-"
    case "$c1" in 2*) ;; *) sleep 1; c2="$(post)";; esac
    echo "$c1 $c2 $code" >> "$OUT/writer.log"
    sleep 0.3
  done
}

# Trước khi tải: đếm đơn vị tính hiện có.
ATOK="$(token_for admin.a)"
count_uoms() {
  curl -fsS -H "Authorization: Bearer $(token_for admin.a)" "$URL/api/uoms?size=1" | sed -n 's/.*"totalItems":\([0-9]*\).*/\1/p'
}
BEFORE="$(count_uoms)"
say "đơn vị tính trước kịch bản: $BEFORE; bật $READERS luồng đọc và 1 luồng ghi"

for n in $(seq 1 "$READERS"); do reader "$n" & done
writer &
sleep 10
say "tải đang chạy; bắt đầu cuốn chiếu $(cat "$DEPLOYED_FILE" 2>/dev/null | tr '\n' ' ')-> $NEW_TAG"

set +e
bash "$STAGING_DIR/rolling-deploy.sh" "$NEW_TAG"
DEPLOY_RC=$?
set -e
sleep 10
touch "$STOP"
wait

# Tổng kết.
TOTAL_READ=$(cat "$OUT"/reader-*.log | wc -l)
BAD_READ=$(cat "$OUT"/reader-*.log | grep -vc '^2' || true)
WRITES=$(wc -l < "$OUT/writer.log")
FIRST_BAD=$(awk '$1 !~ /^2/' "$OUT/writer.log" | wc -l)
FINAL_BAD=$(awk '$1 !~ /^2/ && $2 !~ /^2/' "$OUT/writer.log" | wc -l)
OK_WRITES=$(awk '$1 ~ /^2/ || $2 ~ /^2/' "$OUT/writer.log" | wc -l)
AFTER="$(count_uoms)"

echo
echo "=== Kết quả kịch bản cuốn chiếu ($NEW_TAG) ==="
echo "triển khai:                 mã thoát $DEPLOY_RC"
echo "request đọc:               $TOTAL_READ, lỗi: $BAD_READ"
grep -v '^2' "$OUT"/reader-*.log | sort | uniq -c | sed 's/^/  mã lỗi đọc: /' || true
echo "lần ghi:                   $WRITES, thành công: $OK_WRITES, lần đầu lỗi (đã thử lại): $FIRST_BAD, thất bại sau thử lại: $FINAL_BAD"
echo "đơn vị tính: trước $BEFORE, sau $AFTER, tăng $((AFTER - BEFORE)), ghi thành công $OK_WRITES"

RC=0
[ "$DEPLOY_RC" -eq 0 ] || { echo "THẤT BẠI: triển khai lỗi"; RC=1; }
[ "$BAD_READ" -eq 0 ] || { echo "THẤT BẠI: có request đọc lỗi"; RC=1; }
[ "$FINAL_BAD" -eq 0 ] || { echo "THẤT BẠI: có lần ghi mất sau thử lại"; RC=1; }
[ $((AFTER - BEFORE)) -eq "$OK_WRITES" ] || { echo "THẤT BẠI: số bản ghi không khớp số lần ghi thành công (mất hoặc nhân đôi)"; RC=1; }
[ "$TOTAL_READ" -ge 200 ] || { echo "THẤT BẠI: tải quá ít ($TOTAL_READ request) để kết luận"; RC=1; }
[ "$RC" -eq 0 ] && echo "ĐẠT: không request nào lỗi trong lúc cuốn chiếu (nginx access log: docker compose -p $PROJECT logs nginx)"
exit "$RC"
