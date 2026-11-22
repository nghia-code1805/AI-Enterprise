-- Schema bi của module reporting. Schema do Flyway tạo (spring.flyway.create-schemas).
-- Bảng thật bắt đầu từ GĐ 5; xem docs/phases. Quy ước đặt tên migration: docs/adr/0005-schema-va-flyway-theo-module.md.
COMMENT ON SCHEMA bi IS 'Báo cáo: view và bảng tổng hợp, chỉ đọc (đọc từ bản sao)';
