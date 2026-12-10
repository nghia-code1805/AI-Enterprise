-- Quyền thêm ở lát 2b của dữ liệu chủ (ADR 0028): hủy bản nháp, và hạn mức công nợ là chức năng riêng (tách khỏi sửa khách hàng
-- thường: người sửa thông tin liên hệ không tự nâng được hạn mức bán chịu).

insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'masterdata.customer:cancel',              'masterdata', 'customer',              'cancel', false, 'Hủy bản nháp khách hàng lập sai hoặc không duyệt'),
    (gen_random_uuid(), 'masterdata.supplier:cancel',              'masterdata', 'supplier',              'cancel', false, 'Hủy bản nháp nhà cung cấp lập sai hoặc không duyệt'),
    (gen_random_uuid(), 'masterdata.customer-credit-limit:update', 'masterdata', 'customer-credit-limit', 'update', false, 'Đặt và đổi hạn mức công nợ của khách hàng');
