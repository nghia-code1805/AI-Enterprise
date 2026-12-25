#!/usr/bin/env bash
# Kiểm việc đọc báo cáo từ một bản sao PostgreSQL thật (GĐ 5, ADR 0019 mục "Cập nhật 2026-12-25", ADR 0060):
#   1. câu đọc của báo cáo chạy trên bản sao, không chạy trên database chính;
#   2. số mới ghi ở database chính hiện trên báo cáo trong 20 giây;
#   3. bản sao phát lại chậm thì báo cáo vẫn chạy, `dataAsOf` nói đúng số liệu tới lúc nào;
#   4. bản sao tắt thì chỉ báo cáo trả 503, API khác và health vẫn tốt; bật lại thì báo cáo chạy mà không khởi động lại lõi;
#   5. lõi khởi động được khi bản sao đang tắt.
#
#   bash infra/staging/replica-scenario.sh [thẻ ảnh mep-core]     mặc định: staging (dựng bằng `staging.sh build`)
#
# Chạy ở project riêng `mep-replica` (cổng như staging: đừng chạy cùng lúc), dọn sạch khi thoát; không đụng dữ liệu dev hay staging.
set -Eeuo pipefail
# shellcheck source=lib.sh
. "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

PROJECT="mep-replica"
export MEP_CORE_IMAGE="mep-core:${1:-staging}"
TENANT="0193a000-0000-7000-8000-00000000000a"
API="http://localhost:${STAGING_PORT}/api"
BODY=""
STATUS=""

compose() {
  docker compose -p "$PROJECT" -f "$STAGING_DIR/compose.staging.yml" -f "$STAGING_DIR/compose.replica.yml" "$@"
}

cleanup() {
  compose down -v >/dev/null 2>&1 || true
}
trap cleanup EXIT
trap 'echo "THẤT BẠI ở dòng $LINENO: $BASH_COMMAND" >&2; compose logs --tail 15 core-api-1 >&2 || true' ERR

primary() { compose exec -T postgres psql -U mep -d mep -v ON_ERROR_STOP=1 -qAtc "$1"; }
replica() { compose exec -T postgres-replica psql -U mep -d mep -v ON_ERROR_STOP=1 -qAtc "$1"; }

# Một bút toán thu tiền ghi thẳng vào sổ cái, bỏ qua trigger và khóa ngoại: kịch bản chỉ cần có số để đọc.
book() {
  primary "set session_replication_role = replica;
    with e as (insert into acc.journal_entry (id, tenant_id, org_unit_id, entry_date, fiscal_period_id, source_type, source_doc_type,
        source_doc_id, description, total_amount, retention_until, created_at, created_by)
      select gen_random_uuid(), '$TENANT', gen_random_uuid(), date '2026-12-20', gen_random_uuid(), 'MANUAL', 'JOURNAL_VOUCHER',
        gen_random_uuid(), 'Thử bản sao', $1, date '2036-12-31', now(), gen_random_uuid() returning id)
    insert into acc.journal_line (id, tenant_id, journal_entry_id, line_no, account_code, system_code, debit, credit, created_at, created_by)
      select gen_random_uuid(), '$TENANT', e.id, v.no, v.code, v.code, v.debit, v.credit, now(), gen_random_uuid()
      from e, (values (1, '111', $1, 0), (2, '711', 0, $1)) v(no, code, debit, credit);"
}

# Gọi báo cáo dòng tiền, đặt STATUS và BODY. $1 là ngày bắt đầu: đổi ngày là một khóa khác của bộ nhớ 15 giây.
report() {
  local response
  response="$(curl -s -m 20 -w '\n%{http_code}' -H "Authorization: Bearer $TOKEN" \
    "$API/reports/cash-flow?groupBy=MONTH&from=$1&to=2026-12-31" || true)"
  STATUS="${response##*$'\n'}"
  BODY="${response%$'\n'*}"
}
closing() { printf '%s' "$BODY" | sed -n 's/.*"total":{[^}]*"closing":"\([^"]*\)".*/\1/p'; }
data_as_of() { printf '%s' "$BODY" | sed -n 's/.*"dataAsOf":"\([^"]*\)".*/\1/p'; }

# Gọi một lần và đòi đúng mã HTTP $2.
expect_report() {
  report "$1"
  [ "$STATUS" = "$2" ] || fail "báo cáo trả $STATUS thay vì $2: ${BODY:0:300}"
}

# Chờ báo cáo trả mã $2 (và số dư cuối $3 nếu có) trong $4 giây; đặt WAITED là số giây đã chờ.
await_report() {
  local from="$1" code="$2" amount="$3" limit="$4" started
  started=$(date +%s)
  while :; do
    report "$from"
    if [ "$STATUS" = "$code" ] && { [ -z "$amount" ] || [ "$(closing)" = "$amount" ]; }; then
      WAITED=$(($(date +%s) - started))
      return 0
    fi
    [ $(($(date +%s) - started)) -lt "$limit" ] || fail "báo cáo trả $STATUS, số dư '$(closing)' sau ${limit}s (chờ $code, '$amount'): ${BODY:0:300}"
    sleep 1
  done
}

expect_api_alive() {
  local status
  status="$(curl -s -m 10 -w '\n%{http_code}' -H "Authorization: Bearer $TOKEN" "$API/me" | tail -n 1)"
  [ "$status" = "200" ] || fail "GET /api/me trả $status khi bản sao tắt"
  [ "$(health_of core-api-1)" = "healthy" ] || fail "core-api-1 không khỏe khi bản sao tắt"
}

docker image inspect "$MEP_CORE_IMAGE" >/dev/null 2>&1 || fail "chưa có ảnh $MEP_CORE_IMAGE: bash infra/staging/staging.sh build"

say "dựng database chính, Keycloak, rồi bản sao và một core-api ($MEP_CORE_IMAGE)"
compose up -d postgres keycloak
wait_healthy postgres
primary "create role replicator login replication password 'replicator'"
compose exec -T postgres sh -c 'echo "host replication replicator all scram-sha-256" >> "$PGDATA/pg_hba.conf"'
primary "select pg_reload_conf()" >/dev/null
compose up -d postgres-replica
wait_healthy postgres-replica 60
wait_healthy keycloak
compose up -d core-api-1
wait_healthy core-api-1
[ "$(replica "select pg_is_in_recovery()")" = "t" ] || fail "postgres-replica không ở chế độ phát lại"
TOKEN="$(token_for accountant.a)"

say "1. câu đọc của báo cáo chạy trên bản sao"
book 1000
await_report 2026-01-01 200 1000 20
[ "$(replica "select count(*) > 0 from pg_stat_activity where usename = 'mep_readonly'")" = "t" ] || fail "bản sao không có kết nối mep_readonly"
[ "$(primary "select count(*) from pg_stat_activity where usename = 'mep_readonly'")" = "0" ] || fail "database chính vẫn có kết nối mep_readonly"

say "2. ghi thêm ở database chính, chờ báo cáo cùng điều kiện đổi số (hạn 20 giây, BC-9)"
book 500
await_report 2026-01-01 200 1500 20
say "   báo cáo có số mới sau $WAITED giây"

say "3. bản sao ngừng phát lại: báo cáo giữ số cũ và nói rõ thời điểm số liệu"
replica "select pg_wal_replay_pause()" >/dev/null
sleep 2
paused_at="$(date -u +%Y-%m-%dT%H:%M:%S)"
book 7
expect_report 2026-02-01 200
[ "$(closing)" = "1500" ] || fail "bản sao đang dừng phát lại mà số dư là $(closing)"
[[ "$(data_as_of)" < "$paused_at" ]] || fail "dataAsOf $(data_as_of) mới hơn lúc ngừng phát lại $paused_at"
say "   dataAsOf $(data_as_of), ngừng phát lại trước $paused_at"
replica "select pg_wal_replay_resume()" >/dev/null
await_report 2026-03-01 200 1507 20

say "4. tắt bản sao: chỉ báo cáo trả 503"
compose stop postgres-replica >/dev/null 2>&1
expect_report 2026-04-01 503
[[ "$BODY" == *'"MEP-BI-UNAVAILABLE"'* ]] || fail "thân lỗi không có MEP-BI-UNAVAILABLE"
expect_api_alive
compose start postgres-replica >/dev/null 2>&1
await_report 2026-05-01 200 1507 60
say "   bật lại: báo cáo chạy sau $WAITED giây, lõi không khởi động lại"

say "5. khởi động lại lõi khi bản sao đang tắt"
compose stop postgres-replica >/dev/null 2>&1
compose restart core-api-1 >/dev/null 2>&1
wait_healthy core-api-1
expect_api_alive
expect_report 2026-06-01 503
compose start postgres-replica >/dev/null 2>&1
await_report 2026-07-01 200 1507 60
say "   bật lại: báo cáo chạy sau $WAITED giây"

say "QUA: báo cáo đọc từ bản sao thật"
