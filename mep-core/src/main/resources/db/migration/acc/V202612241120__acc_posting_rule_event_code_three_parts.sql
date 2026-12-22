-- Mã sự kiện ba phần (GĐ 2, thiết kế mục 10, D-7): INV-CSG-OUT, INV-CSG-IN, PUR-GR-REV, SAL-DLV-REV, SAL-RET-GR… không khớp
-- mẫu hai phần của V202612141338. Nới mẫu thành tiền tố module cộng một hoặc hai phần; độ dài cột giữ 20 ký tự.
-- Không sửa migration cũ (đã chạy ở môi trường thật): bỏ ràng buộc tự đặt tên của nó và thêm ràng buộc mới có tên.

alter table acc.posting_rule drop constraint posting_rule_event_code_check;

alter table acc.posting_rule
    add constraint posting_rule_event_code_ck check (event_code ~ '^[A-Z]{2,4}(-[A-Z]{2,6}){1,2}$');
