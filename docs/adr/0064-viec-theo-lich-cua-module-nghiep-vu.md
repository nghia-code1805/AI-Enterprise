# ADR 0064: Module khai việc theo lịch, `platform` chạy hộ

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-25
- **Liên quan:** [mục 9](../spec/09-kien-truc.md); ADR 0016 (hàm đa tenant), 0017 (khung job), 0021 (sổ tenant), 0049 (cổng áp kết quả tích hợp), 0062 (lượt quẹt); điểm chưa chốt "Job `@Scheduled` của module nghiệp vụ"; bản yêu cầu GĐ 5 Q-17

## Bối cảnh

Khung job (`JobRunner`, `WorkerScope`, `TenantDirectory`) nằm trong `platform.internal`, nên module nghiệp vụ không dùng được. Tới nay chưa ai cần: MRP và bảng lương chạy theo yêu cầu, giá thành là chứng từ.

Lát 4 có hai việc cần lịch: lập phiếu bảo trì tới hạn (`maintenance`) và xóa lượt quẹt quá 24 tháng (`hr`).

Một job tự viết phải làm đúng nhiều thứ: khóa để hai worker không chạy trùng, ghi `plt.job_run`, số liệu cho cảnh báo, danh tính hệ thống, mở đúng doanh nghiệp, múi giờ. Mỗi module tự viết thì sớm muộn có chỗ sai.

Người dùng đã chốt Q-17 ngày 2026-12-25.

## Quyết định

1. **Cổng `ScheduledTenantTask` ở `platform.kernel`.** Module cài một bean cho mỗi việc:

   | Hàm | Ý nghĩa |
   |---|---|
   | `name()` | Tên việc, chữ thường gạch nối, dùng cho khóa, `plt.job_run`, số liệu |
   | `permissions()` | Quyền việc này cần, để `@PreAuthorize` của service vẫn chạy |
   | `runBatch()` | Làm một lô cho doanh nghiệp hiện tại, trả số đã làm; 0 là hết việc |

2. **`platform` lo phần còn lại.** Đăng ký lịch từ `mep.jobs.<tên>.cron`, giữ khóa ShedLock, gọi `JobRunner`, rồi đi qua từng doanh nghiệp đang hoạt động. Mỗi lần gọi `runBatch()` là một transaction. Gọi tiếp tới khi trả 0, tối đa 100 lô mỗi doanh nghiệp mỗi lần chạy.
3. **Một doanh nghiệp lỗi không chặn doanh nghiệp khác.** Lô lỗi rollback, sang doanh nghiệp kế tiếp; cả lần chạy ghi `FAILED` để cảnh báo báo.
4. **Việc phải tự chịu được chạy lại.** Chọn việc theo trạng thái dữ liệu ("đã tới hạn mà chưa có phiếu"), không theo "hôm nay chưa chạy". Worker tắt một đêm thì đêm sau làm bù. Chốt chặn cuối là ràng buộc duy nhất ở database.
5. **Khai sai thì worker không khởi động:** thiếu cron, tên trùng nhau, hoặc trùng tên job của `platform`.
6. **Khung job vẫn kín.** Module không dùng `@Scheduled`; `ArchitectureRulesTest` thêm luật chặn annotation này ngoài `platform`.
7. **Xóa dữ liệu quá hạn đi qua hàm database.** Ứng dụng vẫn không có quyền xóa `hr.time_punch`. Hàm `hr.purge_time_punches` chỉ xóa trong doanh nghiệp của transaction và tự từ chối mốc mới hơn 24 tháng, nên gọi sai cũng không mất dữ liệu gần đây.

Phương án đã loại:

- **Mở `JobRunner`, `WorkerScope` cho module.** `WorkerScope` đổi được doanh nghiệp đang làm việc; chỉ một chỗ trong hệ thống nên có quyền đó.
- **Một job chung mỗi đêm chạy mọi việc.** Một việc hỏng làm cả lần chạy hỏng, và không đặt giờ riêng được.
- **Lịch do từng doanh nghiệp đặt.** Chưa ai cần; giờ chạy là việc của bên vận hành.

## Hệ quả

- Thêm việc theo lịch là thêm một bean và một dòng cron.
- Hai việc đầu chạy ban đêm. Phiếu bảo trì tới hạn vì vậy hiện vào sáng hôm sau, không hiện ngay lúc đủ giờ máy.
- Doanh nghiệp tạm ngưng không được chạy: lượt quẹt của họ nằm lại tới khi hoạt động trở lại hoặc tới thủ tục ngừng thuê (mục 12.4).
- `runBatch()` gặp một dòng hỏng thì cả lô hỏng, và đêm nào cũng hỏng. Module phải bỏ qua dòng không làm được ngay từ câu chọn việc.
- Điểm chưa chốt "Job `@Scheduled` của module nghiệp vụ" ở `.claude/CLAUDE.md` đã xóa.
- Xem lại khi: có việc phải chạy nhiều lần mỗi giờ, hoặc danh sách doanh nghiệp dài tới mức đi hết một vòng quá lâu.
