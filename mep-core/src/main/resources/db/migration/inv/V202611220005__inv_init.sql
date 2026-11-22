-- Schema inv của module inventory. Schema do Flyway tạo (spring.flyway.create-schemas).
-- Bảng thật bắt đầu từ GĐ 2; xem docs/phases. Quy ước đặt tên migration: docs/adr/0005-schema-va-flyway-theo-module.md.
COMMENT ON SCHEMA inv IS 'Kho: phiếu kho (stock_move), tồn, lô, giữ hàng, lớp giá';
