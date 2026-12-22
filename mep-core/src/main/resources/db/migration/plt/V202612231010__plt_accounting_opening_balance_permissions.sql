-- Quyền của chứng từ số dư đầu kỳ (ADR 0045). plt.permission thuộc schema plt nên dòng quyền nằm ở migration của plt.

insert into plt.permission (id, code, module, feature, action, sensitive, description) values
    (gen_random_uuid(), 'accounting.opening-balance:read',    'accounting', 'opening-balance', 'read',    false, 'Xem chứng từ số dư đầu kỳ và kết quả đối chiếu'),
    (gen_random_uuid(), 'accounting.opening-balance:create',  'accounting', 'opening-balance', 'create',  false, 'Lập, nạp tệp, trình, xóa bản nháp chứng từ số dư đầu kỳ'),
    (gen_random_uuid(), 'accounting.opening-balance:approve', 'accounting', 'opening-balance', 'approve', false, 'Duyệt hoặc trả về chứng từ số dư đầu kỳ (duyệt đủ cấp thì ghi sổ, tạo công nợ và thẻ)');
