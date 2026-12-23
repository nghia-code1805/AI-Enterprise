-- Chiều lệnh sản xuất của sổ cái (GĐ 3 lát 1, thiết kế GĐ 3 mục 9.1): id của mfg.production_order, không khóa ngoại chéo schema.
-- GeneralLedger kiểm: chỉ 154, 621, 622, 627 mang lệnh, 621 bắt buộc có lệnh.

alter table acc.journal_line add column production_order_id uuid;
create index journal_line_production_order_idx on acc.journal_line (tenant_id, production_order_id, system_code)
    where production_order_id is not null;
comment on column acc.journal_line.production_order_id is 'Lệnh sản xuất chịu chi phí (mfg.production_order), chỉ dòng 154, 621, 622, 627; dòng 621 luôn có';

alter table acc.journal_voucher_line add column production_order_id uuid;
comment on column acc.journal_voucher_line.production_order_id is 'Lệnh sản xuất chịu chi phí (mfg.production_order), chỉ dòng 154, 621, 622, 627';

alter table acc.posting_rule_line add column production_order_field varchar(100);
comment on column acc.posting_rule_line.production_order_field is 'Đường dẫn trường id lệnh sản xuất trong sự kiện; trống là dòng không theo lệnh';
