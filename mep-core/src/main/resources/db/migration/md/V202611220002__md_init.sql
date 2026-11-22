-- Schema md của module masterdata. Schema do Flyway tạo (spring.flyway.create-schemas).
-- Bảng thật bắt đầu từ GĐ 0; xem docs/phases. Quy ước đặt tên migration: docs/adr/0005-schema-va-flyway-theo-module.md.
COMMENT ON SCHEMA md IS 'Dữ liệu chủ: tổ chức, khách hàng, nhà cung cấp, liên kết bù trừ, mặt hàng, đơn vị tính, kho, vị trí';
