-- Chữ để tìm của các danh mục (giao diện C1, ADR 0072): mã, tên (và mã số thuế của đối tác), đã bỏ dấu.
-- Cột do database sinh nên mọi đường ghi (màn hình, nhập tệp, SQL) đều có. Khoảng trắng ngăn hai trường: một từ không khớp vắt
-- từ cuối mã sang đầu tên.

alter table md.org_unit add column search_text text not null
    generated always as (plt.fold(code || ' ' || name)) stored;

alter table md.uom add column search_text text not null
    generated always as (plt.fold(code || ' ' || name)) stored;

alter table md.warehouse add column search_text text not null
    generated always as (plt.fold(code || ' ' || name)) stored;

alter table md.location add column search_text text not null
    generated always as (plt.fold(code || ' ' || name)) stored;

alter table md.item add column search_text text not null
    generated always as (plt.fold(code || ' ' || name)) stored;

alter table md.customer add column search_text text not null
    generated always as (plt.fold(code || ' ' || name || ' ' || coalesce(tax_code, ''))) stored;

alter table md.supplier add column search_text text not null
    generated always as (plt.fold(code || ' ' || name || ' ' || coalesce(tax_code, ''))) stored;
