---
name: mep-feature
description: Quy trình chuẩn để triển khai một việc nghiệp vụ trong MEP (ERP sản xuất, Spring Modulith, kế toán TT99) từ đầu đến cuối — đọc đặc tả docs/spec, đối chiếu checklist giai đoạn docs/phases, thiết kế module/API/sự kiện/bảng, viết migration Flyway, code, test, chạy ModularityTests/verify, review quy tắc, rồi ghi nhật ký giai đoạn. Dùng khi người dùng muốn làm, triển khai, implement, thêm một mục trong GĐ 0–5 (tenant, phân quyền, phê duyệt, đánh số chứng từ, dữ liệu chủ, sổ cái, công nợ, đơn bán, phiếu kho, MRP, giá thành, lương…), thêm chứng từ, bảng hoặc REST API nghiệp vụ, hoặc nói "làm tiếp GĐ…", "tiếp tục", "làm việc kế tiếp", "sửa/bổ sung/làm lại tính năng…". Không dùng cho câu hỏi tra cứu đặc tả thuần (dùng /spec) hoặc khi chỉ sửa tài liệu.
argument-hint: "<việc cần làm, ví dụ: đánh số chứng từ khi duyệt>"
---

# Triển khai một việc nghiệp vụ trong MEP

Mỗi việc đi hết vòng **đặc tả → thiết kế → migration → code → test → kiểm chứng → review → ghi tiến độ**, không phá ranh giới module và không bỏ sót quy tắc bắt buộc trong `CLAUDE.md`. Việc cần làm: `$ARGUMENTS` (nếu trống, lấy việc kế tiếp chưa xong của giai đoạn đang làm và xác nhận với người dùng).

## Bước 0 — Bối cảnh

1. Xác định giai đoạn chứa việc này trong `docs/phases/<base|gdN>/README.md` (`base` là nền tảng kỹ thuật, làm trước GĐ 0). Nếu giai đoạn trước chưa qua cổng kiểm tra, nói với người dùng (lộ trình mục 13 yêu cầu qua cổng trước) và hỏi có làm trước không.
2. Kiểm tra việc đã làm dở chưa: `git status`, tìm bảng/lớp liên quan theo tên trong `docs/thuat-ngu.md`, đọc bảng Nhật ký của giai đoạn. Đã có thì làm tiếp từ chỗ dở, không làm lại.
3. Đối chiếu mục "Điểm chưa chốt" trong `.claude/CLAUDE.md`: nếu việc này chạm một điểm chưa chốt thì phải chốt (hỏi người dùng hoặc đề xuất ADR) trước khi code phụ thuộc vào nó.

## Bước 1 — Đặc tả

| Chủ đề | Đọc |
|---|---|
| Nguyên tắc thiết kế, doanh nghiệp mẫu | mục 1 |
| Dữ liệu chủ, liên kết bù trừ | mục 3, ADR 0008 |
| Quy trình O2C, P2P, Plan-to-Produce, Hire-to-Pay, Record-to-Report | mục 4 |
| Bảng, chứng từ của từng phân hệ | mục 5, `docs/thuat-ngu.md` |
| Hạch toán, posting rule, mã sự kiện | mục 6, ADR 0003, `docs/thuat-ngu.md` |
| Giá thành, thứ tự chạy cuối kỳ | mục 7 |
| Lương, bảo hiểm, thuế TNCN, tham số pháp lý | mục 8, ADR 0006 |
| Kiến trúc, outbox, multi-tenant, thời gian thực | mục 9, ADR 0001, 0002, 0004, 0007 |
| Phân quyền, tách nhiệm, hạn mức duyệt | mục 10 |
| Số dư đầu kỳ, nhập dữ liệu | mục 11 |
| Lưu trữ, không xóa cứng | mục 12 |
| Lộ trình, cổng kiểm tra | mục 13, `docs/phases/` |

Trích ra: bảng và cột chính, chứng từ và vòng đời, mã sự kiện hạch toán, quyền + cặp tách nhiệm + hạn mức duyệt, tham số pháp lý dùng tới, nhãn lưu trữ, dữ liệu đầu kỳ cần nhập. Việc chạm nhiều mục hoặc nhiều module → giao agent `mep-spec-analyst` và dùng bản yêu cầu nó trả về.

## Bước 2 — Thiết kế (trước khi viết code)

Viết bản thiết kế ngắn gồm:

- Module làm chủ dữ liệu (mỗi loại dữ liệu đúng một module làm chủ — nguyên tắc 1).
- Bảng mới/đổi (schema, cột chính, `tenant_id`, `org_unit_id`, RLS), migration cần tạo.
- Thay đổi `XxxApi`, record mới trong `events`, phụ thuộc mới (`allowedDependencies`).
- Luồng transaction: khóa dòng ở đâu, `PlatformApi.publish` (outbox) và `PlatformApi.notifyChange` (change feed) gọi lúc nào, `OutboxHandler` nào chạy ở worker và khai quyền gì, có job `@Scheduled` không (`JobRunner` chỉ `platform` dùng được, xem `rules/java-backend.md`).
- Quyền (`chức-năng:hành-động`), luồng duyệt, cặp tách nhiệm.
- Danh sách test sẽ viết (bước 5).
- Có cần ADR không: đổi chiều phụ thuộc, đảo phụ thuộc với accounting, chốt một điểm chưa chốt, lệch đặc tả → skill `mep-adr`.

Việc chạm từ hai module trở lên hoặc đổi phụ thuộc → giao agent `mep-architect`. Có hạch toán, giá thành, thuế, khóa sổ → thêm agent `mep-accounting-expert` để có bút toán mẫu tính tay.

**Dừng lại trình bày thiết kế cho người dùng** khi: thêm phụ thuộc giữa module, cần ADR, lệch đặc tả, hoặc chốt một điểm chưa chốt. Các trường hợp còn lại cứ làm tiếp.

## Bước 3 — Migration

Skill `mep-migration`. Bảng chứng từ dùng khung `--document`.

## Bước 4 — Code

Thứ tự: entity + repository trong `internal` → service (`@Transactional`, `@PreAuthorize`) → cài đặt `XxxApi` → record sự kiện → controller `@Profile("api")` → `OutboxHandler` và job `@Profile("worker")`.

- Chứng từ (vòng đời, cấp số, duyệt, đảo, nhật ký): skill `mep-document`; thực thể kế thừa `DocumentEntity`, đổi trạng thái chỉ qua `DocumentLifecycle`, không tự gọi `mark…`.
- Cơ chế dùng chung của `platform` ([ADR 0017](../../../docs/adr/0017-co-che-nghiep-vu-dung-chung.md); cách viết ở `rules/java-backend.md`, mục "Cơ chế dùng chung"):
  - sự kiện: service gọi `PlatformApi.publish(eventType, aggregateType, aggregateId, payload)` cùng transaction với chứng từ; bên nhận cài `OutboxHandler<P>` (khai `permissions()`, chịu chạy lại, không giả định thứ tự);
  - giao diện: `PlatformApi.notifyChange(topic, entityId)` ở mọi chỗ ghi;
  - nhật ký thay đổi: `@AuditTrail` trên thực thể, chỉ bắt thay đổi qua JPA;
  - job: lớp `@Profile("worker")` với `@Scheduled` + `@SchedulerLock` + `JobRunner.run`, theo từng tenant qua `WorkerScope.callInTenant`; làm tròn tiền qua `Amounts`.
- Sự kiện hạch toán và posting rule: skill `mep-posting`.
- Thêm phương thức API, phụ thuộc giữa module, đảo phụ thuộc: skill `mep-module-boundary`.
- Endpoint REST: theo mục "Web/API" của `.claude/rules/java-backend.md` (ném `BusinessException` với mã lỗi, `PageQuery` cho danh sách, `If-Match` cho sửa, `saveAndFlush` khi `POST` trả `version`, không handler bất đồng bộ); mã lỗi riêng của module thêm cùng một dòng ở `docs/api/ma-loi.md`; đổi API thì cập nhật `docs/api/openapi.json` (lệnh ở `CLAUDE.md`).

## Bước 5 — Test

| Thay đổi | Test bắt buộc |
|---|---|
| Bảng có `tenant_id` | Cách ly tenant trên PostgreSQL thật |
| Chứng từ | Vòng đời; tự lập tự duyệt bị chặn; cấp số khi duyệt, không trùng khi đồng thời; đã ghi sổ không sửa/xóa (mẫu: `DocumentFlowGateIT`, `DocumentLifecycleIT`) |
| Outbox, change feed, nhật ký | Ghi cùng transaction và mất theo khi rollback; handler chạy lại không nhân đôi kết quả (`@MepWorkerIntegrationTest`, `OutboxProcessor.processBatch()`); `AuditLogIT` cho mẫu `@AuditTrail` |
| Job của worker | `run()` gọi thẳng trong `@MepWorkerIntegrationTest` (`JobRunnerIT`); ghi `plt.job_run`; quyền khai ở job vẫn qua `@PreAuthorize` của service |
| Sự kiện hạch toán | Bút toán đúng mục 6, Nợ = Có; kỳ khóa/thiếu quy tắc → trạng thái lỗi; xử lý lại không ghi trùng |
| Tham số pháp lý | Tra theo ngày; ca chuyển giao hai mức |
| Quyền | Thiếu quyền bị từ chối ở service |
| Endpoint REST | Lỗi ra `ProblemDetail` đúng mã; `POST` qua `ApiRequests.postJson`; danh sách có phân trang; sửa có `If-Match`; `OpenApiDocumentIT` xanh |
| Phụ thuộc module | `ModularityTests` |

Nhiều test hoặc cần Testcontainers → giao agent `mep-test-engineer`.

## Bước 6 — Kiểm chứng

Chạy `/verify` (toàn bộ) hoặc tối thiểu test của module + `ModularityTests`. Không báo xong khi chưa chạy. Báo đúng kết quả: test nào qua, test nào hỏng (kèm output), test nào bị bỏ qua (Testcontainers khi Docker tắt).

## Bước 7 — Review

Giao agent `mep-rule-reviewer` soát diff. Sửa hết mục mức **Chặn**; mục **Nên sửa** thì sửa hoặc nói lý do không sửa.

## Bước 8 — Ghi tiến độ

Skill `mep-phase`: đánh dấu checklist (chỉ khi đã kiểm chứng), thêm dòng Nhật ký. Thuật ngữ, mã sự kiện mới → `docs/thuat-ngu.md`.

## Xong khi

- [ ] Đúng đặc tả; điểm lệch hoặc điểm mới chốt đã có ADR
- [ ] Migration đúng quy ước; bảng nghiệp vụ có `tenant_id` + RLS
- [ ] Không phá ranh giới module (`ModularityTests` qua)
- [ ] Test bắt buộc theo bảng bước 5 đã có và qua
- [ ] Review không còn mục Chặn
- [ ] `docs/phases`, `docs/thuat-ngu.md` đã cập nhật

## Khi gặp lỗi

- Maven báo cần JDK 21: `JAVA_HOME` đang trỏ JDK khác — xem mục Lệnh trong `CLAUDE.md` (máy này có sẵn JAVA_HOME trong `.claude/settings.local.json`).
- `SchemaMigrationIT`/test Testcontainers bị bỏ qua: Docker chưa chạy. Nói rõ với người dùng, đề nghị bật Docker và chạy lại; không coi là đã qua.
- `ModularityTests` hỏng: đọc thông điệp vi phạm, sửa theo skill `mep-module-boundary`; không nới `allowedDependencies` để cho qua khi chưa có lý do thiết kế.
- Agent con thất bại hoặc trả kết quả mơ hồ: tự làm bước đó, ghi chú trong báo cáo cuối.
- Đặc tả mâu thuẫn hoặc thiếu: dừng, nêu rõ chỗ mâu thuẫn (dẫn mục), đề xuất phương án, hỏi người dùng.

## Kịch bản kiểm tra skill

- **Bình thường:** "làm đánh số chứng từ khi duyệt" → GĐ 0; đọc mục 9.4, 10; bảng `plt.doc_sequence` khóa dòng; API cấp số trong `PlatformApi`; test cấp số đồng thời; đánh dấu mục tương ứng trong `docs/phases/gd0`.
- **Lỗi lộ trình + phụ thuộc:** "làm kiểm tra hạn mức công nợ khi lưu đơn bán" khi GĐ 0 chưa qua cổng → cảnh báo lộ trình; nêu rằng sales không được gọi `AccountingApi`, cần đảo phụ thuộc + ADR (mục "Quyết định cần chốt" của GĐ 2).
