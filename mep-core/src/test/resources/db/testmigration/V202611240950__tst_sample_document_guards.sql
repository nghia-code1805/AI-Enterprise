-- Chỉ dùng cho test: gắn các lớp chặn của V202611240900 (plt) vào bảng mẫu và đổi khóa ngoại của dòng mẫu sang khóa ghép theo
-- mẫu đầu – dòng ở docs/db/quy-uoc.md. Không sửa V202611221400 đến V202611221420 vì đã lên main; thay đổi làm bằng migration mới.

-- Đích của khóa ngoại ghép (tenant_id, id): PostgreSQL kiểm tham chiếu bỏ qua RLS nên khóa ngoại một cột để dòng của tenant này
-- trỏ vào đầu của tenant khác; khóa ghép buộc dòng và đầu cùng tenant.
alter table tst.sample_document
    add constraint sample_document_tenant_id_uq unique (tenant_id, id);

-- Cột trỏ về đầu của dòng mẫu là document_id (V202611221420): giữ nguyên tên vì thực thể SampleDocumentLine ánh xạ cột này.
alter table tst.sample_document_line drop constraint sample_document_line_document_id_fkey;
alter table tst.sample_document_line
    add constraint sample_document_line_document_fk
        foreign key (tenant_id, document_id) references tst.sample_document (tenant_id, id);

-- Index mới bắt đầu bằng đúng hai cột của khóa ngoại ghép, thay index một cột document_id cũ (không còn ai phục vụ).
create index sample_document_line_tenant_document_idx on tst.sample_document_line (tenant_id, document_id);
drop index tst.sample_document_line_document_idx;

-- Đã duyệt hoặc đã ghi sổ thì không lùi trạng thái (MEP04). Tên trigger xếp sau sample_document_forbid_change_when_posted
-- nên với dòng POSTED, MEP02 chạy trước.
create trigger sample_document_forbid_status_regression
    before update on tst.sample_document
    for each row execute function plt.forbid_status_regression();

-- Đầu đã ghi sổ thì dòng không thêm, không sửa, không xóa (MEP02).
create trigger sample_document_line_forbid_change_when_header_posted
    before insert or update or delete on tst.sample_document_line
    for each row execute function plt.forbid_line_change_when_header_posted('tst.sample_document', 'document_id');

-- TRUNCATE không đi qua trigger từng dòng (before update or delete) nên bảng chỉ thêm cần trigger riêng cho lệnh này;
-- plt.append_only() báo MEP03 vô điều kiện nên dùng được cho trigger for each statement.
create trigger sample_log_forbid_truncate
    before truncate on tst.sample_log
    for each statement execute function plt.append_only();
