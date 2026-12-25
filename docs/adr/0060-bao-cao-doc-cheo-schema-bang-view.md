# ADR 0060: Báo cáo đọc chéo schema bằng view trong `bi`

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-12-25
- **Liên quan:** [mục 5](../spec/05-phan-he.md), [mục 9.2, 9.7](../spec/09-kien-truc.md); [ADR 0004](0004-multi-tenant-rls.md), [ADR 0005](0005-schema-va-flyway-theo-module.md), [ADR 0007](0007-polling-15-giay.md), [ADR 0011](0011-rls-bien-phien-va-role-database.md), [ADR 0019](0019-van-hanh-quan-sat-va-cong-quan-ly.md); [bản yêu cầu GĐ 5](../phases/gd5/yeu-cau.md) Q-4, Q-5, Q-8

## Bối cảnh

Quy tắc module cấm nối bảng giữa các schema: dữ liệu của module khác đọc qua API của nó. Báo cáo quản trị lại cần gộp bán hàng, kho, sản xuất và kế toán trên hàng trăm nghìn dòng. Gọi API từng module thì chạy trên database chính và không gộp nổi số lớn.

Đặc tả mục 5 nói dùng materialized view. PostgreSQL không cho bật phân quyền theo dòng (RLS) trên materialized view: lệnh báo lỗi `"…" is not a table`. Dữ liệu của mọi doanh nghiệp thuê sẽ nằm chung mà không có lớp chặn nào.

Người dùng chốt theo đề xuất ngày 2026-12-25.

## Quyết định

1. **View thường trong schema `bi` được nối thẳng bảng của module khác.** Đây là ngoại lệ duy nhất của quy tắc "không join chéo schema", chỉ cho `bi` và chỉ để đọc. Không module nào khác có ngoại lệ này.
2. **Mọi view khai `security_invoker = true`.** View chạy bằng quyền của người gọi, nên RLS của bảng gốc vẫn chặn theo doanh nghiệp, và bảng mà `mep_readonly` không được đọc (lương, dữ liệu cá nhân) thì view cũng không đọc được.
3. **Không dùng materialized view.** Đặc tả mục 5 sửa theo.
4. **Chỉ `mep_readonly` đọc được view.** Quyền mặc định của schema `bi` đang cấp cả ghi cho `mep_app`; thu lại.
5. **Code của `reporting` chỉ đọc `bi.*`,** qua kết nối chỉ đọc (trỏ sang bản sao được). Không câu SQL nào trong `reporting` nhắc tên schema khác.
6. **Đọc trong một transaction chỉ đọc có đặt tenant.** `platform.kernel` có một cổng mở transaction trên kết nối chỉ đọc và đặt `app.tenant_id`. Không có tenant thì cổng báo lỗi, không trả kết quả rỗng.
7. **Giữ kết quả 15 giây trong bộ nhớ của từng core-api.** Khóa gồm doanh nghiệp, tập đơn vị được xem, có được xem giá vốn hay không, tên báo cáo và tham số. Quyền kiểm trước khi hỏi bộ nhớ.
8. **Máy kiểm trong build:** view chỉ nằm ở `bi`, có `security_invoker`, có cột `tenant_id`, `mep_app` không có quyền; không có materialized view ở bất kỳ schema nào; `reporting` không nhắc schema khác.

Phương án đã loại:

- **Gọi API của từng module.** Đọc database chính, và mỗi báo cáo phải kéo dữ liệu thô về rồi tự gộp.
- **Bảng tổng hợp cập nhật theo sự kiện.** Nhanh hơn, nhưng phải giữ đồng bộ khi chứng từ bị đảo và khi giá vốn đổi sau. Để dành cho báo cáo nào đo thấy chậm.
- **View thường, chạy bằng quyền chủ view.** Bảng gốc có `force row level security` nên vẫn bị chặn theo doanh nghiệp, nhưng việc thu quyền đọc bảng nhạy cảm của `mep_readonly` không còn tác dụng.
- **Redis cho bộ nhớ 15 giây.** Thêm một hạ tầng cho dữ liệu sống 15 giây.

## Hệ quả

- **View buộc chặt vào cột của bảng gốc.** PostgreSQL từ chối xóa cột hoặc đổi kiểu cột đang được view dùng. Migration của module khác muốn làm vậy phải xóa view rồi tạo lại trong cùng migration. Đổi tên cột thì view vẫn chạy và giữ tên cũ ở phía `bi`. Lỗi hiện ra ngay lúc chạy migration, không âm thầm.
- `ModularityTests` không thấy phụ thuộc này vì nó nằm trong SQL. Danh sách view và bảng gốc ghi ở [`docs/db/quy-uoc.md`](../db/quy-uoc.md) khi có code.
- Số trên báo cáo trễ bằng độ trễ của bản sao cộng tối đa 15 giây. Mỗi phản hồi ghi rõ số liệu tính tới lúc nào.
- Truy vấn dài trên bản sao có thể bị PostgreSQL hủy khi xung đột với việc phát lại nhật ký. Báo cáo trả 503 và người dùng bấm lại. Hướng dẫn triển khai phải nêu `hot_standby_feedback`.
- **Chưa kiểm:** `security_invoker` có từ PostgreSQL 15 và dự án dùng bản 17, nhưng repo chưa có view nào. Việc đầu tiên của lát 0 là test chứng minh hai doanh nghiệp không thấy số của nhau qua view.
- Xem lại khi: một báo cáo vượt 2 giây ở 100.000 dòng hóa đơn (chuyển riêng nó sang bảng tổng hợp), hoặc bản sao quá tải kéo dài (tách `reporting`, mục 9.6).
