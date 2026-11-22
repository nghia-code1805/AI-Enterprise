# ADR 0005: Mỗi module một schema PostgreSQL và một thư mục Flyway

- **Trạng thái:** Đã chấp nhận
- **Ngày:** 2026-11-22 (dựng khung code)
- **Liên quan:** [mục 9.3](../spec/09-kien-truc.md#93-cấu-trúc-code), ADR 0001

## Bối cảnh

Đặc tả yêu cầu mỗi module sở hữu một schema, một thư mục Flyway, không khóa ngoại và không join chéo schema. Cần chọn cách chạy Flyway cho 11 schema trong một database.

## Quyết định

- **Một Flyway chuẩn của Spring Boot** (không tự viết bộ chạy migration):
  - `spring.flyway.schemas = plt,md,sal,pur,inv,mfg,qms,hr,acc,fin,bi`, `create-schemas: true`;
  - bảng lịch sử `flyway_schema_history` nằm ở schema đầu tiên (`plt`);
  - `locations` = 11 thư mục `classpath:db/migration/<schema>` (trong `mep-core/src/main/resources`).
- **Đặt tên migration theo thời điểm** để các thư mục không trùng số phiên bản:
  `V<yyyyMMddHHmm>__<schema>_<mô_tả>.sql`, ví dụ `V202612011030__sal_create_sales_order.sql`. Bộ khởi tạo dùng `V2026112200NN__<schema>_init.sql`.
- Migration **luôn ghi rõ schema** (`create table sal.sales_order …`), không dựa vào `search_path`.
- Chỉ profile `api` chạy migration; `worker` tắt Flyway.
- Không khóa ngoại chéo schema; tham chiếu sang module khác chỉ lưu id.
- Lõi dùng `spring.modulith.detection-strategy: explicitly-annotated`: chỉ gói có `@ApplicationModule` là module (vì `vn.mep.contracts` từ `mep-contracts` cũng nằm dưới `vn.mep`). `ModularityTests` chặn gói cấp 1 nào trong `mep-core` quên khai báo.

## Hệ quả

- Dùng được toàn bộ hỗ trợ sẵn của Boot (actuator, test slice, `@ServiceConnection`).
- Thứ tự migration là thứ tự thời gian chung cho mọi module; hai nhánh tạo migration cùng phút thì đổi tên lúc merge.
- Nếu sau này tách một module thành service (mục 9.6), chuyển thư mục migration của nó sang service mới với lịch sử Flyway riêng.
- Migration đã chạy ở môi trường thật thì không sửa; thay đổi cấu trúc theo hai bước (thêm cột trước, xóa cột cũ ở lần sau).
