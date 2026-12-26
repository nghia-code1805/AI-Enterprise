# ADR 0049: Hóa đơn điện tử qua gateway; gateway ghi kết quả về lõi bằng hàm `SECURITY DEFINER`

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-22
- **Liên quan:** mục 4.1 bước 4, mục 9.1, 9.4 (đoạn "Gửi sang hệ thống ngoài"), mục 9.7, mục 12.2; ADR 0002 (outbox), ADR 0013 (token dịch vụ không có tenant), ADR 0016 (hàm `SECURITY DEFINER`), ADR 0017 (khung job); bản yêu cầu GĐ 2 Q-5, B-6, B-7; điểm chưa chốt "Gateway gọi lõi thay mặt một tenant" và "Job `@Scheduled` của module nghiệp vụ" của `.claude/CLAUDE.md`

## Bối cảnh

Hóa đơn bán là hóa đơn GTGT điện tử, gửi qua nhà cung cấp dịch vụ hóa đơn. Gateway giữ chứng thư số, thử lại và giới hạn tốc độ (mục 9.1). Mục 9.4: worker gọi gateway kèm khóa idempotency, gateway làm xong thì gọi API của lõi để ghi kết quả. Gateway lỗi thì hóa đơn "chờ phát hành", không chặn nghiệp vụ (checklist GĐ 2).

Token của gateway không mang `tenant_id` (ADR 0013): lõi không đặt được tenant, bảng có RLS thấy 0 dòng. Đây là điểm chưa chốt, hẹn chốt ở tích hợp đầu tiên, tức lần này. Hai hướng đã ghi: token exchange của Keycloak, hoặc hàm `SECURITY DEFINER` nhận mã việc rồi tự tra tenant.

Người dùng chọn phương án đề xuất của Q-5 ngày 2026-12-22.

## Quyết định

1. **Việc tích hợp là dữ liệu của `platform`.**
   - Bảng `plt.integration_job` (theo tenant, RLS) ghi: loại việc (`EINVOICE_ISSUE`…), chứng từ nguồn, trạng thái (`PENDING`, `SENT`, `SUCCEEDED`, `FAILED`), số lần gửi, lỗi gần nhất.
   - Module nghiệp vụ tạo việc qua cổng `IntegrationJobs` của `platform.kernel`, trong transaction của chứng từ (cùng đường outbox).
2. **Gửi đi.**
   - Job `integration-dispatch` của worker (ở `platform`) nhận các việc `PENDING` trong một transaction ngắn, gọi HTTP **ngoài** transaction, rồi ghi `SENT` hoặc lịch thử lại trong transaction thứ hai (không gọi HTTP trong transaction ghi database). Việc gửi sang gateway kèm `Idempotency-Key` bằng id của việc và thân tự đủ: người bán, người mua, dòng hàng, thuế đã tính.
   - Gateway nhận thì trả `202`, giữ việc ở database nhỏ của nó và gọi nhà cung cấp.
   - Gửi lại cùng id thì gateway không phát hành hai lần.
3. **Nhà cung cấp hóa đơn sau một cổng ở gateway.**
   - Interface `EInvoiceProvider` trong `mep-integration`.
   - MVP có bản giả lập (`SimulatedEInvoiceProvider`: cấp số, ký giả, trả XML mẫu), đủ để chạy cổng GĐ 2.
   - Một nhà cung cấp thật do người dùng chọn trước triển khai thật đầu tiên.
   - Thông tin tài khoản dịch vụ hóa đơn của từng tenant nằm ở gateway, do `mep-ops` cấu hình, không qua lõi.
4. **Ghi kết quả về lõi không cần tenant trong token.**
   - Gateway gọi `POST /api/integration/jobs/{id}/result` bằng token dịch vụ (quyền `integration.callback:write`, đã khai ở `mep.security.service-clients`). Thân service tự kiểm principal là `ServiceClient` (cùng cách `Operators.requireOperator()`), nên người dùng của tenant có mã quyền trong token cũng bị từ chối.
   - Service gọi hàm `SECURITY DEFINER` `plt.accept_integration_result(job_id, kết quả)`, do `mep_cross_tenant` làm chủ (ADR 0016). Hàm tự tra tenant của việc, rồi thêm một dòng `plt.integration_result` mang `tenant_id` đó.
   - Mỗi việc một kết quả cuối (chỉ mục duy nhất): gửi lại là không làm gì, nên gateway gửi lại an toàn mà không cần `Idempotency-Key`.
   - Hàm trả id của dòng, hoặc rỗng khi id việc không có.
   - Thân kết quả tối đa 2 MiB (XML hóa đơn).
5. **Áp kết quả trong tenant.**
   - Job `integration-results` của worker nằm ở `platform` (`JobRunner`, `WorkerScope.callInTenant`, ADR 0017). Job đọc kết quả mới của từng tenant đang hoạt động và gọi bean `IntegrationResultHandler` (cổng ở `platform.kernel`) của loại việc đó, mỗi kết quả một transaction.
   - `sales` cài handler cho `EINVOICE_ISSUE`:
     - **thành công:** ghi số, ký hiệu, ngày hóa đơn và tệp XML (bảng chỉ thêm, mã SHA-256), rồi phát SAL-INV;
     - **thất bại:** hóa đơn về "chờ phát hành" kèm lỗi, người dùng gửi lại được (tạo việc mới).
   - Module nghiệp vụ không tự viết job: đi qua job của `platform` và cổng ở `kernel`.
6. **SAL-INV phát khi hóa đơn đã phát hành.** Khoản mở 131 mang số hóa đơn điện tử; ngày hạch toán là ngày hóa đơn.
7. **Tệp XML** lưu trong bảng chỉ thêm của `sal` (cột `bytea`, mã băm). Kho lưu trữ chống ghi đè (Object Lock, mục 12.2) để triển khai thật đầu tiên.

Phương án đã loại:

- **Token exchange của Keycloak để gateway lấy token mang `tenant_id`:** gateway phải được phép đóng vai mọi tenant, phạm vi rộng hơn nhiều so với "ghi kết quả cho một việc đã có". Cần thêm cấu hình Keycloak phải giữ đồng bộ.
- **Gateway trả kết quả ngay trong phản hồi HTTP (đồng bộ):** nhà cung cấp và cơ quan thuế có thể chậm hoặc lỗi lâu, nên worker giữ kết nối và transaction quá lâu. Đặc tả mục 9.4 đã chọn gọi ngược.
- **Mỗi module tự viết job áp kết quả:** chạm điểm chưa chốt về job của module nghiệp vụ, trong khi cổng ở `kernel` đủ dùng.

## Hệ quả

- Đóng điểm chưa chốt "Gateway gọi lõi thay mặt một tenant". Cách làm dùng lại cho ngân hàng, BHXH, máy chấm công: thêm loại việc và một `IntegrationResultHandler`.
- Điểm chưa chốt "Job `@Scheduled` của module nghiệp vụ" vẫn mở cho MRP (GĐ 3). Tích hợp không cần nó.
- Lõi cần core-worker để áp kết quả; gateway cần database riêng (mục 9.1) và cấu hình tài khoản hóa đơn theo tenant.
- `POST` của client dịch vụ vẫn không có `Idempotency-Key` (ADR 0014). Đường kết quả chống trùng bằng "một kết quả mỗi việc".
- **[CM]** Cần đối chiếu NĐ 123/2020 và NĐ 70/2025:
  - loại hóa đơn (có mã hay không mã của cơ quan thuế);
  - ngày hóa đơn khi phát hành trễ;
  - hóa đơn điều chỉnh, thay thế.
- Mở điểm mới: nhà cung cấp hóa đơn điện tử thật, và nơi lưu XML chống ghi đè (trước triển khai thật).
- Xem lại khi: một tích hợp cần gateway đọc dữ liệu của tenant (không chỉ ghi kết quả), hoặc có nhiều gateway.

## Cập nhật 2026-12-25: loại việc chỉ đọc

GĐ 5 lát 2c thêm việc `BANK_STATEMENT_FETCH` (lấy sao kê ngân hàng). Cách gửi và nhận kết quả giữ nguyên. Hai điểm khác với hóa đơn điện tử:

- **Được báo thất bại khi không biết chắc.** Quy tắc "lỗi mập mờ không bao giờ thành `FAILED`" bảo vệ việc có tác dụng ở ngoài. Hỏi sao kê không đổi gì ở ngân hàng, nên hết số lần hỏi thì báo `FAILED` để người dùng nạp tệp.
- **Không có ngân hàng thì gateway vẫn khởi động**, vì doanh nghiệp còn đường nạp sao kê từ tệp.

Trường mới của kết quả trống thì gateway không gửi đi, để lõi bản cũ (từ chối trường lạ) vẫn nhận được.

## Cập nhật 2026-12-26: văn bản về hóa đơn đã đổi

Từ 01/07/2026, NĐ 254/2026/NĐ-CP thay NĐ 123/2020 và NĐ 70/2025; TT 91/2026/TT-BTC (Điều 10) hướng dẫn xử lý hóa đơn sai và trả lại hàng. Các điểm **[CM]** ở mục Hệ quả đối chiếu theo hai văn bản mới này. Phải đọc văn bản gốc trước khi làm hủy và thay thế hóa đơn (đợt bổ sung, lát 3) và trước khi nối nhà cung cấp thật.
