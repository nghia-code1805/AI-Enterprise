# ADR 0002: Hàng đợi sự kiện là bảng outbox trong PostgreSQL

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-11-21
- **Liên quan:** [mục 9.4](../spec/09-kien-truc.md#94-luồng-sự-kiện--bút-toán-hàng-đợi-nằm-trong-postgresql), ADR 0001, ADR 0003

## Bối cảnh

Chứng từ nghiệp vụ (phiếu kho, hóa đơn, bảng lương) phải sinh bút toán đúng một lần, không mất, không trùng, kể cả khi tiến trình chết giữa chừng. Dùng message broker riêng thì phải giải bài toán ghi DB và gửi tin trong hai hệ thống khác nhau.

## Quyết định

- core-api ghi chứng từ và một dòng vào `plt.outbox_event` **trong cùng transaction**.
- core-worker lấy sự kiện bằng `SELECT … FOR UPDATE SKIP LOCKED` (quét mỗi 2–5 giây), ghi bút toán và đánh dấu đã xử lý trong cùng một transaction.
- Sự kiện lỗi (thiếu quy tắc hạch toán, kỳ đã khóa) chuyển trạng thái lỗi cho kế toán xử lý; không chặn nghiệp vụ.
- Chỉ khóa kỳ khi không còn sự kiện chờ hoặc lỗi thuộc kỳ đó.
- Việc gửi sang hệ thống ngoài đi cùng đường: worker gọi integration-gateway qua HTTP kèm header `Idempotency-Key` (`vn.mep.contracts.IntegrationHeaders`).

## Hệ quả

- Không cần Kafka; độ trễ hạch toán vài giây là chấp nhận được ([mục 9.7](../spec/09-kien-truc.md#97-thời-gian-thực-độ-trễ-tối-đa-1020-giây)).
- Bảng outbox phải có index theo trạng thái và dọn dẹp/partition định kỳ.
- Không dùng event publication registry của Spring Modulith cho luồng hạch toán; outbox là của platform và có trạng thái nghiệp vụ (lỗi, chờ kế toán xử lý).
