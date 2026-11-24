-- Hai hàm trigger dùng chung nữa cho chứng từ (mục 12.2), cùng phong cách và cùng cách gắn với ba hàm ở
-- V202611221320: hàm đặt ở plt, trigger gắn vào bảng nào thì viết trong migration của schema sở hữu bảng đó.
--   create trigger sales_order_forbid_status_regression before update on sal.sales_order
--       for each row execute function plt.forbid_status_regression();
--   create trigger sales_order_line_forbid_change_when_header_posted
--       before insert or update or delete on sal.sales_order_line
--       for each row execute function plt.forbid_line_change_when_header_posted('sal.sales_order', 'sales_order_id');
-- Mã lỗi riêng MEP04 (lùi trạng thái) nối tiếp MEP01, MEP02, MEP03; chặn dòng của chứng từ đã ghi sổ dùng lại MEP02.

create function plt.forbid_status_regression() returns trigger
language plpgsql
as $$
begin
    -- Dòng cũ đã duyệt hoặc đã ghi sổ chỉ được giữ nguyên trạng thái hoặc đi tiếp APPROVED -> POSTED. Dòng cũ ở trạng thái
    -- khác (nháp, chờ duyệt, NULL) đi đâu cũng được: chờ duyệt bị từ chối thì về nháp để sửa tiếp. Trạng thái mới NULL
    -- cũng là lùi nên không lọt qua bằng cách xóa trạng thái. Mọi so sánh với new.status phải an toàn với NULL (is distinct
    -- from, is not distinct from): viết new.status = 'POSTED' thì APPROVED -> NULL cho NULL, cả điều kiện thành NULL và bị
    -- coi là không vi phạm. Vế old.status luôn khác NULL ở đây nhờ điều kiện in (...) đứng trước.
    if old.status in ('APPROVED', 'POSTED')
            and new.status is distinct from old.status
            and not (old.status = 'APPROVED' and new.status is not distinct from 'POSTED') then
        raise exception using
            errcode = 'MEP04',
            message = format(
                'Không lùi được trạng thái chứng từ %s.%s id=%s từ %s sang %s: chứng từ đã duyệt hoặc đã ghi sổ chỉ đi tiếp, muốn hủy thì lập chứng từ đảo (mục 12.2).',
                tg_table_schema, tg_table_name, old.id, old.status, coalesce(new.status, 'NULL'));
    end if;
    return new;
end;
$$;

comment on function plt.forbid_status_regression() is
    'Trigger before update for each row: dòng cũ ở APPROVED hoặc POSTED chỉ được giữ nguyên trạng thái hoặc đi APPROVED sang POSTED, còn lại báo lỗi MEP04 (không lùi trạng thái đã duyệt, mục 12.2); dòng cũ nháp, chờ duyệt hoặc NULL đi đâu cũng được; đổi sang status NULL từ APPROVED hoặc POSTED cũng báo MEP04. Bảng dùng phải có cột id và status. Không thay forbid_change_when_posted (chặn sửa mọi cột của dòng POSTED, MEP02): hai trigger bổ sung nhau, trigger xếp tên trước chạy trước';

create function plt.forbid_line_change_when_header_posted() returns trigger
language plpgsql
as $$
declare
    v_head_table regclass;
    v_head_column text;
    v_row jsonb;
    v_head_ids uuid[];
    v_head_id uuid;
    v_status text;
begin
    if tg_nargs <> 2 then
        raise exception using
            errcode = '22023',
            message = format(
                'Trigger plt.forbid_line_change_when_header_posted trên %s.%s cần đúng hai tham số: bảng đầu (ví dụ ''sal.sales_order'') và cột trỏ về đầu (ví dụ ''sales_order_id''), nhận được %s',
                tg_table_schema, tg_table_name, tg_nargs);
    end if;
    v_head_table := tg_argv[0]::regclass;
    v_head_column := tg_argv[1];

    -- Tên bảng đầu sai thì ép regclass ở trên đã báo lỗi (an toàn: đóng). Tên cột sai thì to_jsonb(...) -> cột cho NULL, mọi
    -- id bị lọc bỏ và trigger không bảo vệ gì mà không báo lỗi (mở), nên kiểm cột có thật trong dòng của câu lệnh. Dòng đang
    -- có theo tg_op: delete chỉ có old, insert chỉ có new, update có cả hai (cùng cấu trúc nên kiểm new). Cột có mặt mà giá trị
    -- NULL cho jsonb 'null' (khác NULL của SQL), nên phân biệt được cột vắng với cột trỏ về đầu bị NULL.
    if tg_op = 'DELETE' then
        v_row := to_jsonb(old);
    else
        v_row := to_jsonb(new);
    end if;
    if (v_row -> v_head_column) is null then
        raise exception using
            errcode = '22023',
            message = format(
                'Trigger plt.forbid_line_change_when_header_posted trên %s.%s: bảng không có cột "%s" (tham số thứ hai, cột trỏ về đầu %s), nên không bảo vệ được dòng; kiểm lại tên cột khi gắn trigger',
                tg_table_schema, tg_table_name, v_head_column, v_head_table);
    end if;

    -- Đầu của dòng cũ (update, delete) và đầu của dòng mới (insert, update): đổi cột trỏ về đầu để chuyển dòng vào hoặc ra
    -- khỏi chứng từ đã ghi sổ cũng bị chặn. to_jsonb đọc cột theo tên truyền vào trigger, plpgsql không đọc được new.<cột> động.
    if tg_op in ('UPDATE', 'DELETE') then
        v_head_ids := array_append(v_head_ids, (to_jsonb(old) ->> v_head_column)::uuid);
    end if;
    if tg_op in ('INSERT', 'UPDATE') then
        v_head_ids := array_append(v_head_ids, (to_jsonb(new) ->> v_head_column)::uuid);
    end if;
    -- (dòng có cột đó nhưng giá trị NULL, ví dụ cột trỏ về đầu cho phép NULL, thì không có đầu nào để kiểm và được qua)

    for v_head_id in select distinct h from unnest(v_head_ids) as h where h is not null loop
        -- Đọc theo quyền và tenant của người gọi (không security definer): đầu của tenant khác không thấy được, và khóa ngoại
        -- ghép (tenant_id, <đầu>_id) đã buộc dòng cùng tenant với đầu.
        -- for share: khóa dòng đầu xung đột với update ghi sổ đầu (for no key update) nhưng không xung đột với khóa của khóa
        -- ngoại (for key share) hay với một for share khác. Nhờ vậy ở READ COMMITTED, đổi dòng khi đầu đang được ghi sổ ở
        -- transaction khác thì chờ transaction đó xong rồi đọc lại trạng thái đã commit (POSTED -> MEP02), còn ghi sổ đầu thì
        -- chờ các thay đổi dòng đang dở; không còn khe hở dòng lọt vào đầu vừa ghi sổ.
        execute format('select status from %s where id = $1 for share', v_head_table) into v_status using v_head_id;
        if v_status is not distinct from 'POSTED' then
            raise exception using
                errcode = 'MEP02',
                message = format(
                    'Chứng từ %s id=%s đã ghi sổ nên không được thêm, sửa, xóa dòng %s.%s, chỉ lập chứng từ đảo (mục 12.2).',
                    v_head_table, v_head_id, tg_table_schema, tg_table_name);
        end if;
    end loop;

    if tg_op = 'DELETE' then
        return old;
    end if;
    return new;
end;
$$;

comment on function plt.forbid_line_change_when_header_posted() is
    'Trigger before insert or update or delete for each row của bảng dòng, tham số: tg_argv[0] = bảng đầu có schema (''sal.sales_order''), tg_argv[1] = cột của bảng dòng trỏ về id của đầu (''sales_order_id''). Đầu chứng từ của dòng (cũ và/hoặc mới) đang POSTED thì báo lỗi MEP02. Gắn sai tham số (không đúng hai tham số, hoặc cột không có trong bảng dòng) thì báo lỗi 22023 ngay khi có thay đổi dòng đầu tiên thay vì âm thầm không bảo vệ gì (bảng đầu sai tên tự báo lỗi qua regclass). Đọc đầu bằng select status from <bảng đầu> where id = ... for share theo quyền và tenant của người gọi: khóa share trên dòng đầu giữ tới hết transaction, xung đột với update ghi sổ đầu nên thay đổi dòng chờ ghi sổ đang dở của cùng đầu (rồi đọc lại trạng thái đã commit, POSTED thì MEP02) và ghi sổ đầu chờ thay đổi dòng đang dở; hai thay đổi dòng của cùng đầu không chặn nhau. Cẩn thận khi hai transaction cùng thay đổi dòng rồi cùng sửa đầu: cả hai giữ share, mỗi bên chờ bên kia nên PostgreSQL báo deadlock, vì vậy luồng ghi chứng từ nên khóa đầu trước (select for update) rồi mới đụng dòng. Đầu phải có cột id và status, người gọi có quyền update trên bảng đầu';
