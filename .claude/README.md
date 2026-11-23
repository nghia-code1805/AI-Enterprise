# Thư mục `.claude` — bộ công cụ Claude Code cho MEP

Cấu hình dùng chung cho cả nhóm (commit vào repo), trừ `settings.local.json` là cấu hình riêng từng máy (đã gitignore).

```text
.claude/
├── CLAUDE.md             hướng dẫn làm việc cho Claude (nạp mỗi phiên, cùng CLAUDE.md gốc)
├── README.md             file này — mục lục cho người
├── settings.json         quyền, hook, ngôn ngữ trả lời — dùng chung
├── settings.local.json   riêng máy (JAVA_HOME…) — không commit
├── rules/                quy tắc chi tiết, chỉ nạp khi Claude làm việc với đường dẫn tương ứng
├── skills/               quy trình nhiều bước; Claude tự chọn theo mô tả, hoặc gọi /tên-skill
├── agents/               vai chuyên trách để Claude giao việc (subagent)
├── commands/             lệnh gõ tay /tên-lệnh
└── hooks/                script Node chạy tự động (đầu phiên, trước/sau khi ghi file)
```

## Lệnh (`commands/`)

| Lệnh | Việc |
|---|---|
| `/verify [core\|integration\|contracts]` | `mvnw verify` bằng JDK 21, tóm tắt lỗi theo nguyên nhân, nêu test bị bỏ qua |
| `/modularity` | Chỉ chạy `ModularityTests`, giải thích vi phạm ranh giới module |
| `/dev-up [db\|api\|worker\|gateway\|all]` | Bật PostgreSQL dev (cổng 55432), Keycloak dev (cổng 8280) và các tiến trình, kiểm tra health |
| `/phase-status [base\|gdN]` | Tiến độ base và GĐ 0–5, việc kế tiếp, cổng kiểm tra |
| `/review-mep [phạm vi]` | Review thay đổi theo quy tắc MEP (agent `mep-rule-reviewer`, thêm `mep-accounting-expert` khi chạm hạch toán) |
| `/spec <chủ đề>` | Tra cứu đặc tả, trả lời có dẫn mục |

## Skill (`skills/`)

| Skill | Dùng khi |
|---|---|
| `mep-feature` | Triển khai một việc nghiệp vụ trọn vòng — skill điều phối chính |
| `mep-migration` | Tạo/sửa migration Flyway; có script `scripts/new-migration.mjs` sinh đúng tên và khung bảng theo `docs/db/quy-uoc.md` |
| `mep-module-boundary` | Thêm API/sự kiện, phụ thuộc giữa module, đảo phụ thuộc với accounting, đọc lỗi `ModularityTests` |
| `mep-document` | Chứng từ: vòng đời, duyệt, cấp số, chứng từ đảo, nhật ký, lưu trữ |
| `mep-posting` | Sự kiện hạch toán, posting rule, Nợ = Có, kỳ khóa |
| `mep-adr` | Viết ADR, đồng bộ CLAUDE.md và rules |
| `mep-spec-sync` | Sửa đặc tả: Markdown và docx gốc cùng lúc |
| `mep-phase` | Đánh dấu checklist, ghi nhật ký giai đoạn |

## Agent (`agents/`)

| Agent | Vai | Sửa file? |
|---|---|---|
| `mep-spec-analyst` | Trích yêu cầu từ đặc tả, có dẫn mục và điểm chưa chốt | Không |
| `mep-architect` | Thiết kế module/API/sự kiện/bảng/luồng transaction, xác định ADR cần viết | Không |
| `mep-accounting-expert` | Kế toán TT99: ma trận hạch toán, bút toán mẫu tính tay, giá thành | Không |
| `mep-test-engineer` | Viết và chạy test (unit, Modulith, Testcontainers) | Có (test) |
| `mep-rule-reviewer` | Soát thay đổi theo quy tắc dự án, báo theo mức Chặn/Nên sửa/Gợi ý | Không |

## Rules (`rules/`)

| File | Nạp khi làm việc với |
|---|---|
| `java-backend.md` | Mã Java của `mep-core`, `mep-integration`, `mep-contracts` |
| `module-boundaries.md` | Mã Java của `mep-core`, `ModularityTests` |
| `flyway-migrations.md` | `mep-core/src/main/resources/db/migration/**` |
| `accounting.md` | Module `accounting`, các gói `events`, migration `acc` |
| `legal-params-payroll.md` | Module `hr`, `platform`, migration `hr`, `plt` |
| `testing.md` | Thư mục `src/test` của các module |
| `integration-gateway.md` | `mep-integration`, `mep-contracts` |
| `frontend.md` | `mep-web` |
| `docs.md` | `docs/`, `README.md`, `CLAUDE.md` |

## Hook (`hooks/`, khai báo trong `settings.json`)

| Hook | Sự kiện | Việc |
|---|---|---|
| `session-context.mjs` | Đầu phiên, sau `/clear`, sau compact | Đưa vào ngữ cảnh: nhánh git, JDK, giai đoạn đang làm (`base` trước, rồi `gd0`…), việc kế tiếp |
| `guard-migrations.mjs` | Trước Edit/Write | Hỏi lại trước khi sửa migration đã có trên `main` |
| `check-conventions.mjs` | Sau Edit/Write | Soát quy ước Java/SQL để báo sớm (chốt chặn là build: `ArchitectureRulesTest`, `SchemaLintIT` (quy ước bảng), NullAway, Spotless, enforcer — ADR 0009, `docs/db/quy-uoc.md`); vi phạm chắc chắn → Claude phải sửa ngay; dấu hiệu đáng ngờ → nhắc Claude tự xét |

Hook chạy bằng `node` dạng exec (không qua shell), nên chạy được cả khi Claude Code dùng Git Bash lẫn PowerShell.

## Cài trên máy mới

1. Cần Node.js trên PATH (có sẵn nếu cài Claude Code qua npm).
2. Tạo `.claude/settings.local.json` trỏ JDK 21 để `./mvnw` chạy được ngay:

   ```json
   { "env": { "JAVA_HOME": "C:\\Program Files\\Java\\jdk-21.0.12.1" } }
   ```

3. Mở Claude Code trong repo, gõ `/hooks` để xem hook đã nạp, `/agents` để xem agent.

## Bảo trì

- Quy tắc đổi (ADR mới) → sửa `CLAUDE.md` gốc, file tương ứng trong `rules/`, và ghi "Lịch sử thay đổi" trong `.claude/CLAUDE.md`.
- Chốt một "Điểm chưa chốt" → xóa dòng đó trong `.claude/CLAUDE.md`; nếu liên quan khung migration thì sửa `skills/mep-migration/scripts/new-migration.mjs`.
- Thêm skill/agent/lệnh → cập nhật bảng trong file này.
- Thử hook bằng payload giả (đường dẫn tuyệt đối dạng Windows):

  ```bash
  echo '{"tool_input":{"file_path":"C:/…/Enterprise/mep-core/src/main/java/vn/mep/sales/SalesApi.java"}}' | node .claude/hooks/check-conventions.mjs
  ```

  Không in gì = không phát hiện vấn đề.
