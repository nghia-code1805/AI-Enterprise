-- Duyệt đề nghị tăng hạn mức công nợ (ADR 0050): quyền riêng, người giữ khác người đề nghị. Giảm hạn mức vẫn dùng
-- masterdata.customer-credit-limit:update và có hiệu lực ngay. Tenant đã có phải giao tay quyền mới cho vai trò của mình.

insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'masterdata.customer-credit-limit:approve', 'masterdata', 'customer-credit-limit', 'approve', false, 'Duyệt hoặc từ chối đề nghị tăng hạn mức công nợ của khách hàng');
