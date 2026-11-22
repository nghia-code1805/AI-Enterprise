-- Schema plt của module platform. Schema do Flyway tạo (spring.flyway.create-schemas).
-- Bảng thật bắt đầu từ GĐ 0; xem docs/phases. Quy ước đặt tên migration: docs/adr/0005-schema-va-flyway-theo-module.md.
COMMENT ON SCHEMA plt IS 'Nền tảng: tenant, người dùng, vai trò, phê duyệt, đánh số chứng từ, nhật ký, tham số pháp lý, outbox';
