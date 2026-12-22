-- Loại thuế GTGT của mặt hàng (GĐ 2, thiết kế mục 2.3, D-19): nhãn để chứng từ mua bán tra thuế suất ở plt.legal_param
-- (khóa vat.rate.<loại viết thường>) theo ngày chứng từ. md chỉ lưu nhãn, không lưu thuế suất: thuế suất là tham số pháp lý.
-- Đổi cấu trúc (DDL) nên không cần đặt app.tenant_id; mặt hàng đã có nhận STANDARD.

alter table md.item add column vat_category text not null default 'STANDARD';

alter table md.item add constraint item_vat_category_ck
    check (vat_category in ('STANDARD', 'REDUCED', 'ZERO', 'EXEMPT', 'NOT_DECLARED'));

comment on column md.item.vat_category is 'Loại thuế GTGT: STANDARD | REDUCED | ZERO (tra vat.rate.<loại> theo ngày) | EXEMPT (không chịu thuế) | NOT_DECLARED (không phải kê khai, tính nộp); sửa được';
