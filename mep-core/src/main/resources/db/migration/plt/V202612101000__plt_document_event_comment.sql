-- Ý kiến của người duyệt (mục 10.4, ADR 0026): cột comment của plt.document_event trở thành ý kiến thật của người trình, trả về hoặc
-- duyệt. Dấu "lần duyệt này dùng ngoại lệ tách nhiệm" (ADR 0022) trước đây nằm trong chính cột comment dưới dạng chuỗi
-- 'SEPARATION_EXCEPTION'; tách ra cột riêng để người dùng nhập ý kiến mà không đè hay giả được dấu đó.
--
-- Bảng chỉ thêm dòng nên không sửa được các dòng cũ: dòng APPROVE ghi trước migration này có comment = 'SEPARATION_EXCEPTION' và cờ mới
-- là false. Chưa có tenant thật nào dùng khung này (GĐ 0) nên chỉ database dev và test có dòng như vậy; lớp đọc không ánh xạ lại chúng
-- (ánh xạ theo chuỗi sẽ cho người dùng gõ đúng chuỗi đó để giả dấu ngoại lệ).

alter table plt.document_event
    add column separation_exception boolean not null default false,
    add constraint document_event_exception_ck check (not separation_exception or action = 'APPROVE');

comment on column plt.document_event.comment is 'Ý kiến của người trình, trả về hoặc duyệt (tối đa 500 ký tự, đã bỏ khoảng trắng hai đầu); null khi không có. Bắt buộc khi trả về nháp (kiểm ở DocumentLifecycle, ADR 0026)';
comment on column plt.document_event.separation_exception is 'true khi lần APPROVE này dùng ngoại lệ tách nhiệm của Giám đốc (ADR 0022); chi tiết ở plt.separation_exception';
