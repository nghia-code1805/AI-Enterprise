# Base M8 — Tài liệu và đồng bộ (kế hoạch)

> Mốc cuối của nền tảng kỹ thuật (trước GĐ 0). Chỉ chạm tài liệu, comment, test hạ tầng nhỏ; **không đổi hành vi sản phẩm**. Nhánh `base/m8-docs`, cắt từ `main` tại 8c2145f.

**Mục tiêu:** đặc tả, ADR, `CLAUDE.md`, rules, checklist giai đoạn và hook nói cùng một điều với code sau M1–M7; gom các việc nhỏ đã hoãn từ M1–M7 mà thuộc loại tài liệu/comment.

**Ràng buộc chung:** tiếng Việt có dấu, câu ngắn, dùng đúng `docs/thuat-ngu.md`; không đọc/in/commit `mep-web/public/config.local.json` hay khóa PrimeNG; không `--amend`, không `--no-verify`; commit tiếng Việt kiểu `docs(m8): …` kèm trailer `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`; không đụng project compose `mep` (dữ liệu dev); không `docker compose down -v`; một tiến trình nặng mỗi lúc (máy ít RAM); ADR đã chấp nhận không viết lại ý nghĩa (chỉ sửa sự thật sai như con số; ghi chú "Cập nhật M8" cuối mục nếu cần); không sửa migration; mọi con số/tên trong tài liệu phải kiểm với code (grep) trước khi viết.

## Task 1 — Đặc tả: Keycloak (mục 9.2, 9.3, 10.5) + docx

Skill `mep-spec-sync` (đọc `.claude/skills/mep-spec-sync/SKILL.md`). Việc:
- `docs/spec/09-kien-truc.md`: dòng "Công nghệ" (9.2) bỏ "JWT … để sau thay bằng Keycloak": Keycloak đã là nhà cấp danh tính ngay từ đầu (ADR 0013); lõi và gateway là OAuth2 resource server; frontend đăng nhập code + PKCE; thêm Keycloak vào bảng thành phần triển khai (chạy gì, số bản, dữ liệu: database `keycloak` riêng trên cùng cụm PostgreSQL ở dev; production ghi "database riêng của Keycloak"); mục 9.3 và dòng "Multi-tenant" nói claim `tenant_id` do Keycloak cấp vào JWT. Kiểm cả quan sát/cổng quản lý/ảnh Docker (ADR 0019) có cần một câu ở 9.x không (chỉ thêm nếu mục đó đang nói sai hoặc thiếu hiển nhiên).
- `docs/spec/10-phan-quyen.md` 10.5: "Đăng nhập hai lớp" thực hiện bằng MFA của Keycloak; thêm bullet nói việc xác thực do Keycloak, quyền nghiệp vụ do lõi (ADR 0013), token thu hồi/hiệu lực (cửa sổ tối đa 330 giây — kiểm ADR 0013 trước).
- Rà `docs/spec` còn chỗ nào nói "JWT tự cấp"/"sau thay bằng Keycloak" (grep) và sửa.
- **Sửa file docx gốc** `Mô hình hệ thống doanh nghiệp sản xuất (MEP).docx` đúng các đoạn tương ứng: kiểm không có `~$*.docx` và Word không chạy; sao lưu docx vào thư mục scratchpad trước; Python chưa cài trên máy — dùng node: giải nén docx (zip) → sửa `word/document.xml` đúng đoạn (giữ run/định dạng, kể cả khi chữ bị tách nhiều `<w:t>`) → nén lại giữ nguyên thứ tự và kiểu nén của các phần tử (`[Content_Types].xml` đứng đầu) → mở lại bằng cách giải nén và trích văn bản để xác nhận khớp Markdown. Nếu cần cài gói npm toàn cục hoặc công cụ mới thì dùng `npm` trong thư mục tạm của scratchpad, không cài vào repo. Không làm được an toàn thì dừng và báo (DONE_WITH_CONCERNS), không để docx hỏng. Có thể dùng skill `anthropic-skills:docx` làm tham khảo.
- Cập nhật `docs/README.md` (ngày/ghi chú đặc tả nếu cần).

## Task 2 — ADR và checklist

- ADR 0013: sửa "tối đa 300 giây" thành cửa sổ thực ≤ 330 giây (lệch đồng hồ 30 giây) theo đúng nội dung trong code (`MepJwtValidators`, cấu hình clock skew); ghi thêm các thứ M6 đã đưa vào mà ADR chưa nói: allowlist `mep.security.user-clients`, `MEP_OIDC_JWK_SET_URI`, `MEP_OIDC_TOKEN_URI`, guard secret gateway (`GatewayStartupGuard`) — mỗi thứ một–hai câu, chỉ khi ADR chưa có; kiểm bằng code.
- Rà tất cả ADR 0001–0019: trạng thái đúng, liên kết chéo không hỏng, bảng trong `docs/README.md` đủ 19 dòng khớp tiêu đề từng ADR; script kiểm link markdown tương đối cho `docs/`, `.claude/`, `mep-web/README.md`, `CLAUDE.md` (không cần commit script).
- `docs/phases/gd0/README.md`: các mục cơ chế đã làm ở base ghi "cơ chế ở base (M5…)" — GĐ 0 giữ phần nghiệp vụ; đối chiếu từng dòng checklist GĐ 0 với `docs/spec/13-lo-trinh.md` và ADR 0013/0016/0017 (chỉ chỉnh dòng nói cơ chế đã có). Kiểm hook `.claude/hooks/session-context.mjs` đã coi base là giai đoạn đang làm khi base chưa xong và chuyển sang GĐ 0 khi M8 xong (đọc logic suy từ checklist; chưa đánh dấu M8 — controller làm).

## Task 3 — Đồng bộ CLAUDE.md, rules, agents, comment

Kiểm từng khẳng định với code (lệnh, tên lớp, số cổng, tên biến), sửa chỗ lệch, bỏ lặp:
- `CLAUDE.md`: dòng Hiện trạng (M8 là mục cuối còn lại sau task này — để controller chốt ở cuối), `curl` dưới PowerShell dùng `curl.exe`, nêu phạm vi `ArchitectureRulesTest`, kiểm mọi lệnh ở bảng Lệnh còn đúng (chỉ đọc/grep, không chạy lệnh nặng).
- `.claude/CLAUDE.md`: dòng lịch sử 2026-11-23 thiếu "Đối tượng" (điền); thêm dòng lịch sử M8; kiểm bảng "Điểm chưa chốt" không còn điểm đã chốt.
- `.claude/rules/java-backend.md`: hai bullet `TenantContext` chồng nhau → gộp; `testing.md` nhắc `TENANT_SCOPE_ONLY_IN_ENTRY_POINTS`; `frontend.md` đã đồng bộ ở M7 (chỉ kiểm).
- `.claude/agents/mep-rule-reviewer.md` (~dòng 18): nâng theo FORCE RLS/`nullif`/FK ghép/`SECURITY DEFINER`; các agent/skill khác còn nhắc tên cũ (grep `Task 9`, `Task 11`, `sau có thể thay bằng Keycloak`).
- Comment/Javadoc/README (không đổi hành vi): `infra/docker/README.md:36`, `infra/observability/README.md:3`, `application-perf.yml:43`, `ObservabilityAssetsIT.java:42`, `ManagementPortIT.java:89` bỏ nhắc "Task 9/11"; `MepSecurityPropertiesTest:63-66`, `SecurityWebIT:247` Javadoc; `CoreApiClient` Javadoc thêm `ResourceAccessException`; comment `SchemaMigrationIT` nói đúng nguyên nhân; `platform/internal/package-info.java` liệt kê đúng gói con hiện có; spec thiết kế `docs/superpowers/specs/2026-11-22-base-be-fe-design.md` mục M3 gọi `PermissionResolver` là "SPI" → sửa. Sau khi sửa Java phải chạy `.\mvnw.cmd spotless:apply` rồi `.\mvnw.cmd -B -pl mep-core -am verify -DskipITs` (JDK 21; một tiến trình nặng).
- **Việc không làm ở M8** (ghi vào danh sách hoãn của GĐ 0/GĐ 1/GĐ 5 nếu chưa có): đổi hành vi code, test mới cần Docker lớn, hạ tầng `ObservabilityAssetsIT` kiểm nhãn, cải tiến `smoke.sh`, guard DB `PerfApplication.main`.

## Task 4 — Cổng cuối (controller, không giao implementer)

`./mvnw -B clean verify` với Docker bật (ghi số test), `npm run verify` nếu mep-web bị chạm, kiểm link, review toàn nhánh (opus), ghi `docs/phases/base/README.md` (tick M8, cổng "cố ý vi phạm từng loại quy tắc" nếu đủ điều kiện, trạng thái "Xong — GĐ 0 có thể bắt đầu", dòng nhật ký), cập nhật Hiện trạng ở `CLAUDE.md`, ff-merge, báo cáo "Quyết định tôi đã tự đưa ra".
