-- Tài khoản chi tiết mở dưới tài khoản LÁ của danh mục TT99 (ADR 0029, ý kiến của mep-accounting-expert), không chỉ dưới cấp 1.
--
-- catalog_code là nút gần nhất của danh mục mà số hiệu nối tiếp (112 cho 1121; 1331 cho 13311; 6428 cho 64281): kế toán đọc số phát
-- sinh theo cấp 2, 3 của Phụ lục II nên chi tiết phải nằm dưới đúng nút đó, không nhảy cóc về cấp 1. system_code (cấp 1) giữ để gom
-- báo cáo. Bảng acc.account chưa có dòng nào ở mọi môi trường (danh mục còn rỗng nên chưa mở được tài khoản nào), nên thêm cột
-- not null được; nếu có dòng thì migration dừng, đúng như mong muốn.
-- Việc "catalog_code phải là lá còn hiệu lực" cần đọc danh mục nên kiểm ở AccountService.create, không viết thành ràng buộc.

alter table acc.account add column catalog_code varchar(10) not null;

alter table acc.account drop constraint account_parent_fk;
alter table acc.account drop constraint account_under_system_ck;
drop index acc.account_parent_idx;

alter table acc.account
    add constraint account_catalog_fk foreign key (catalog_code) references acc.system_account (code),
    -- số hiệu nối tiếp nút danh mục và dài hơn; nút danh mục nằm dưới tài khoản cấp 1 của tài khoản này
    add constraint account_under_catalog_ck check (
        code <> catalog_code and starts_with(code, catalog_code) and starts_with(catalog_code, system_code)),
    add constraint account_tenant_id_catalog_uq unique (tenant_id, id, catalog_code),
    -- cha và con cùng một nút danh mục (khóa ngoại ghép): chặn cha ở nhánh khác của danh mục kể cả khi ghi bằng SQL thuần
    add constraint account_parent_fk foreign key (tenant_id, parent_id, catalog_code)
        references acc.account (tenant_id, id, catalog_code);

create index account_parent_idx on acc.account (tenant_id, parent_id, catalog_code);
create index account_catalog_idx on acc.account (catalog_code, tenant_id);

comment on column acc.account.catalog_code is 'Tài khoản lá của danh mục TT99 mà số hiệu nối tiếp (mọi cấp); cha và con cùng catalog_code; số hiệu bắt đầu bằng mã này và dài hơn';
comment on column acc.account.system_code is 'Tài khoản cấp 1 của danh mục TT99 chứa catalog_code (để gom báo cáo); số hiệu của tài khoản bắt đầu bằng mã này';
comment on column acc.account.code is 'Số hiệu duy nhất trong tenant không phân biệt hoa thường, không đổi sau khi tạo; bắt đầu bằng catalog_code và dài hơn, nên không bao giờ trùng số hiệu của danh mục';
