-- Sửa tài khoản ngân hàng của khách hàng đòi đăng nhập hai lớp (ADR 0023, mục 2: nhóm "Sửa tài khoản ngân hàng của NCC, KH, nhân viên").
-- Quyền được thêm ở lát 2 việc 4 GĐ 1 (V202612151610) mà chưa đặt cờ; tài khoản này là nơi hoàn tiền cho khách nên cùng nhóm với
-- masterdata.supplier-bank-account:update (đã đặt cờ từ V202612111700). Chỉ đổi cờ, không đổi danh mục quyền.

update plt.permission set requires_mfa = true where code = 'masterdata.customer-bank-account:update';
