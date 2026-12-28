-- Bỏ dấu tiếng Việt và đổi về chữ thường để tìm theo chữ (giao diện C1, ADR 0072): "Thép CUỘN" thành "thep cuon".
-- Chữ hoa có dấu nằm ngay trong bảng thay thế vì lower() của database dùng locale C chỉ đổi được chữ không dấu.
-- normalize(NFC) trước để chữ gõ dấu rời (NFD) cho cùng kết quả.
-- Cột sinh sẵn search_text dựa vào hàm này: đổi cách bỏ dấu là phải sinh lại các cột đó trong cùng migration.

create function plt.fold(p_text text) returns text
    language sql immutable strict parallel safe
as $$
    select lower(translate(normalize(p_text, NFC),
        'àÀáÁảẢãÃạẠăĂằẰắẮẳẲẵẴặẶâÂầẦấẤẩẨẫẪậẬèÈéÉẻẺẽẼẹẸêÊềỀ'
            || 'ếẾểỂễỄệỆìÌíÍỉỈĩĨịỊòÒóÓỏỎõÕọỌôÔồỒốỐổỔỗỖộỘơƠờỜớỚởỞ'
            || 'ỡỠợỢùÙúÚủỦũŨụỤưƯừỪứỨửỬữỮựỰỳỲýÝỷỶỹỸỵỴđĐ',
        'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaeeeeeeeeeeeeee'
            || 'eeeeeeeeiiiiiiiiiioooooooooooooooooooooooooooooo'
            || 'oooouuuuuuuuuuuuuuuuuuuuuuyyyyyyyyyydd'))
$$;

comment on function plt.fold(text) is 'Chữ thường, không dấu, để tìm theo chữ (ADR 0072)';
