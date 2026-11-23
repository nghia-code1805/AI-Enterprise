-- Ba hàm trigger dùng chung (mục 12.2: không xóa cứng dữ liệu kế toán, chứng từ đã ghi sổ không sửa). Hàm đặt ở plt,
-- còn trigger gắn vào bảng nào thì viết trong migration của schema sở hữu bảng đó, ví dụ:
--   create trigger sales_order_forbid_delete before delete on sal.sales_order
--       for each row execute function plt.forbid_delete_unless_draft();
-- Hai hàm đầu đọc cột id và status của dòng cũ (status là chữ 'DRAFT', 'POSTED', ...), nên bảng dùng chúng phải có
-- đúng hai cột đó, và status phải khai báo not null. Hai hàm vẫn an toàn khi status là NULL (so sánh bằng is distinct
-- from, không bằng <>): dòng status NULL không phải nháp nên không xóa được; không phải POSTED nên sửa được để sửa lại
-- dữ liệu hỏng. Mã lỗi riêng MEP01, MEP02, MEP03 (SQLSTATE 5 ký tự) để tầng ứng dụng nhận ra và báo thông điệp phù hợp.

create function plt.forbid_delete_unless_draft() returns trigger
language plpgsql
as $$
begin
    if old.status is distinct from 'DRAFT' then
        raise exception using
            errcode = 'MEP01',
            message = format(
                'Không xóa được %s.%s id=%s: chỉ chứng từ nháp mới được xóa; chứng từ đã duyệt hoặc đã ghi sổ chỉ hủy bằng chứng từ đảo (mục 12.2).',
                tg_table_schema, tg_table_name, old.id);
    end if;
    return old;
end;
$$;

comment on function plt.forbid_delete_unless_draft() is
    'Trigger before delete for each row: chỉ cho xóa dòng có status = DRAFT, còn lại (kể cả status NULL) báo lỗi MEP01 (chứng từ đã duyệt hoặc đã ghi sổ chỉ hủy bằng chứng từ đảo, mục 12.2). Bảng dùng phải có cột id và status, status not null';

create function plt.forbid_change_when_posted() returns trigger
language plpgsql
as $$
begin
    if old.status is not distinct from 'POSTED' then
        raise exception using
            errcode = 'MEP02',
            message = format(
                'Chứng từ đã ghi sổ không được sửa, chỉ lập chứng từ đảo: %s.%s id=%s (mục 12.2).',
                tg_table_schema, tg_table_name, old.id);
    end if;
    return new;
end;
$$;

comment on function plt.forbid_change_when_posted() is
    'Trigger before update for each row: dòng có status = POSTED (theo giá trị cũ) không được sửa, báo lỗi MEP02; chuyển APPROVED sang POSTED vẫn được vì giá trị cũ chưa phải POSTED; dòng status NULL không phải POSTED nên sửa được. Bảng dùng phải có cột id và status, status not null';

create function plt.append_only() returns trigger
language plpgsql
as $$
begin
    raise exception using
        errcode = 'MEP03',
        message = format('Bảng %s.%s chỉ được thêm dòng, không sửa, không xóa', tg_table_schema, tg_table_name);
end;
$$;

comment on function plt.append_only() is
    'Trigger before update or delete for each row: bảng chỉ được thêm dòng (nhật ký thay đổi, sổ chỉ ghi thêm), mọi sửa hoặc xóa đều báo lỗi MEP03. Không đòi hỏi cột nào';
