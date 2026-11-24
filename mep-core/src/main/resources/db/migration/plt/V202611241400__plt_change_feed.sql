-- Change feed: nguồn của GET /api/updates (ADR 0007, ADR 0017) — module platform, schema plt.
-- Quy ước: docs/adr/0005-schema-va-flyway-theo-module.md, docs/db/quy-uoc.md. Luôn ghi rõ schema; không khóa ngoại chéo schema.
--
-- Mỗi thay đổi một dòng (topic, id): module nghiệp vụ gọi PlatformApi.notifyChange trong transaction của chứng từ; giao diện
-- hỏi "từ phiên bản X có gì mới" mỗi 15 giây. Lời hứa với người dùng là "không bao giờ sót thay đổi": phiên bản (seq) phải
-- tăng đúng theo THỨ TỰ COMMIT trong một tenant, nếu không người đọc đã đọc tới seq lớn sẽ không bao giờ thấy dòng seq nhỏ
-- commit sau (cấp seq lúc insert thì giao dịch dài commit muộn bị bỏ sót). Nên seq KHÔNG cấp lúc insert mà cấp lúc commit.

-- Một sequence chung cho mọi tenant: seq duy nhất toàn cục, và trong MỘT tenant tăng đúng theo thứ tự commit (xem trigger).
-- "cache 1 no cycle" viết tường minh vì tính đúng đắn phụ thuộc vào nó: nếu mỗi phiên giữ trước một khối giá trị (cache > 1) thì
-- phiên A lấy khối 1..20, phiên B lấy 21..40, giao dịch commit sau của A lại nhận 2 < 21 và thứ tự seq không còn là thứ tự commit.
-- Quyền usage, select cho mep_app đến từ default privileges của V202611221301 (trigger chạy với quyền của người ghi).
create sequence plt.change_feed_seq cache 1 no cycle;

create table plt.change_feed (
    id         uuid         primary key,                     -- UUID v7 do ứng dụng sinh, không default (ADR 0010)
    tenant_id  uuid         not null,
    seq        bigint       check (seq > 0),                 -- null từ lúc insert tới lúc commit; trigger cấp lúc commit, sau đó không đổi
    topic      varchar(100) not null,                        -- <module>.<bảng>, cùng dạng aggregate_type của outbox, ví dụ sal.sales_order
    entity_id  uuid         not null,                        -- id của đối tượng đã đổi (bảng của module nguồn, không khóa ngoại)
    changed_at timestamptz  not null,                        -- ứng dụng đặt theo Clock lúc gọi notifyChange (không phải lúc commit)
    changed_by uuid         not null                         -- người dùng của phiên (TenantContext.SYSTEM_USER_ID cho job)
);

-- Người đọc lấy "seq > since" theo thứ tự seq của một tenant; cũng cho max(seq) của tenant. Duy nhất vì seq từ một sequence.
create unique index change_feed_tenant_seq_uq on plt.change_feed (tenant_id, seq);

-- Hàm dọn tìm các dòng đã quá hạn lưu (changed_at < p_before) mà không quét cả bảng.
create index change_feed_changed_at_idx on plt.change_feed (changed_at);

-- Cách ly tenant bằng Row-Level Security (ADR 0004, ADR 0011). Biểu thức policy phải đúng nguyên văn (SchemaLintIT kiểm).
alter table plt.change_feed enable row level security;
alter table plt.change_feed force row level security;
create policy change_feed_tenant_isolation on plt.change_feed
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Ứng dụng chỉ được thêm dòng, đọc, và gán seq (trigger bên dưới chạy với quyền của người ghi): không sửa topic/entity_id của dòng
-- đã ghi và không xóa. Việc xóa chỉ do hàm dọn plt.purge_change_feed (SECURITY DEFINER) làm, cùng lúc đẩy mốc plt.change_feed_horizon.
revoke update, delete on plt.change_feed from mep_app;
grant update (seq) on plt.change_feed to mep_app;

-- Cấp seq lúc commit. Constraint trigger "deferrable initially deferred" chạy lúc COMMIT (trước khi commit thật sự), mỗi dòng một lần:
--   1. pg_advisory_xact_lock theo tenant: giao dịch của CÙNG tenant xếp hàng ở đây; khóa giữ tới khi commit xong nên giao dịch
--      sau chỉ lấy được seq sau khi giao dịch trước đã commit. Vì vậy seq lớn hơn <=> commit muộn hơn, trong một tenant;
--      người đọc thấy seq = n thì mọi seq < n của tenant đó đã commit và đã thấy được.
--   2. nextval rồi gán cho dòng. Rollback thì trigger không bao giờ chạy: không có seq mồ côi, dòng cũng không ai thấy.
--      Không gán được (update không thấy dòng, ví dụ RLS ẩn dòng vì app.tenant_id đổi giữa chừng) thì phải làm hỏng commit: một
--      dòng commit với seq = null người đọc không bao giờ thấy và hàm dọn không bao giờ xóa, tức là mất thay đổi trong im lặng.
-- Giao dịch của tenant khác không chờ nhau (khóa theo tenant). Khóa đòi giao dịch không giữ khóa dòng mà giao dịch khác cùng tenant
-- đang chờ trong lúc commit; điều đó đúng với mọi giao dịch ghi bình thường (khóa dòng nhả ở commit, không chờ thêm khóa nào lúc commit).
create function plt.change_feed_assign_seq() returns trigger
language plpgsql
as $$
begin
    perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended('mep:change_feed:' || new.tenant_id::text, 0));
    update plt.change_feed set seq = nextval('plt.change_feed_seq') where id = new.id;
    if not found then
        raise exception 'plt.change_feed: không gán được seq cho dòng % (dòng không còn thấy được lúc commit)', new.id;
    end if;
    return null;
end;
$$;

create constraint trigger change_feed_assign_seq after insert on plt.change_feed
    deferrable initially deferred
    for each row execute function plt.change_feed_assign_seq();

-- Mốc dọn THEO TENANT: mọi dòng của tenant có seq lớn hơn purged_through chưa từng bị dọn; dòng có seq <= purged_through có thể
-- đã bị dọn. Người đọc có since < purged_through có thể đã sót thay đổi đã dọn nên phải tải lại (reset). Một dòng cho mỗi tenant
-- từng có dòng bị dọn, do hàm plt.purge_change_feed tạo và nâng; tenant chưa từng bị dọn không có dòng (đọc là 0).
-- Mốc theo tenant (không dùng một mốc chung): với mốc chung, hễ một tenant nào đó hoạt động suốt ngày đêm thì lần dọn nào cũng đẩy
-- mốc, và mọi người dùng của tenant im lặng bị reset (tải lại cả màn hình) mỗi chu kỳ dọn. Mốc theo tenant chỉ đẩy khi chính tenant đó
-- có dòng bị xóa.
-- Khóa chính id uuid do quy ước bảng (SchemaLintIT); id do hàm dọn sinh bằng gen_random_uuid() (UUID v4, PostgreSQL 17 chưa có v7):
-- bảng nhỏ, một dòng mỗi tenant, không phân trang theo id. Bảng không có version, created_*, updated_*: dòng chỉ do hàm dọn ghi
-- (một luồng theo khóa của job), người dùng không sửa nên không cần khóa lạc quan (ADR 0017).
create table plt.change_feed_horizon (
    id             uuid        primary key,
    tenant_id      uuid        not null,
    purged_through bigint      not null check (purged_through > 0),
    purged_at      timestamptz not null,
    constraint change_feed_horizon_tenant_uq unique (tenant_id)
);

alter table plt.change_feed_horizon enable row level security;
alter table plt.change_feed_horizon force row level security;
create policy change_feed_horizon_tenant_isolation on plt.change_feed_horizon
    using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    with check (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

-- Ứng dụng chỉ đọc mốc của tenant mình: mốc chỉ đổi qua hàm dọn (nếu ứng dụng tự hạ mốc thì người đọc sẽ không được báo reset khi cần).
revoke insert, update, delete on plt.change_feed_horizon from mep_app;

-- Hàm dọn chạy với quyền của mep_cross_tenant (bỏ qua RLS): xóa dòng của mọi tenant và đẩy mốc từng tenant. Quyền tối thiểu:
-- đọc/xóa change_feed; đọc/thêm/sửa mốc (upsert cần cả ba). Role và quyền trên schema plt do V202611241000 cấp.
grant select, delete on plt.change_feed to mep_cross_tenant;
grant select, insert, update on plt.change_feed_horizon to mep_cross_tenant;

-- Hàm tạo bằng chính mep_cross_tenant (set role) để nó là chủ ngay từ đầu; mọi câu lệnh liên quan tới hàm nằm trong khối
-- set role ... reset role (xem V202611241000 và docs/db/quy-uoc.md, mục Hàm SECURITY DEFINER đa tenant).
set role mep_cross_tenant;

-- Xóa dòng đã quá hạn lưu (changed_at < p_before) của MỌI tenant và, trong cùng câu lệnh, nâng mốc của từng tenant có dòng bị xóa
-- lên seq lớn nhất đã xóa của tenant đó; trả số dòng đã xóa. Thời điểm do người gọi truyền (bean Clock), không dùng now().
--   Bất biến: dòng bị xóa luôn có seq <= mốc của tenant, nên người đọc có since >= mốc thấy đủ mọi dòng seq > since.
--   Dòng chưa hết hạn mà có seq nhỏ hơn mốc (giao dịch notify muộn nhưng commit trước giao dịch đã hết hạn) vẫn nằm lại tới khi hết
--   hạn; chỉ khiến người đọc ở phiên bản thấp hơn mốc phải reset thêm một lần, không sót thay đổi.
--   Mốc không bao giờ lùi: greatest(cũ, mới). Tenant không có dòng bị xóa thì mốc không đổi (không reset oan người dùng của họ).
-- Giả định: không giao dịch nào mở lâu hơn thời hạn lưu (24 giờ) giữa lúc gọi notifyChange và commit; giao dịch như vậy có thể commit
-- một dòng với seq nhỏ hơn mốc, và dòng đó người đọc đã qua mốc sẽ không thấy. mep.db.* chỉ giới hạn từng câu lệnh và từng khoảng
-- nghỉ, không giới hạn tổng thời gian transaction; giả định giữ nhờ transaction của api là một request, của worker là một job.
-- Chỉ trả số đếm, không trả dữ liệu của dòng nào.
create function plt.purge_change_feed(p_before timestamptz)
    returns bigint
    language plpgsql
    security definer
    set search_path = pg_catalog, pg_temp
as $function$
declare
    v_deleted bigint;
begin
    with d as (
        delete from plt.change_feed f
        where f.changed_at < p_before
        returning f.tenant_id, f.seq
    ), h as (
        insert into plt.change_feed_horizon as z (id, tenant_id, purged_through, purged_at)
        select gen_random_uuid(), d.tenant_id, max(d.seq), p_before
        from d
        where d.seq is not null
        group by d.tenant_id
        on conflict (tenant_id) do update
            set purged_through = greatest(z.purged_through, excluded.purged_through),
                purged_at = greatest(z.purged_at, excluded.purged_at)
        returning 1
    )
    select count(*) into v_deleted from d;

    return v_deleted;
end;
$function$;

revoke all on function plt.purge_change_feed(timestamptz) from public;
grant execute on function plt.purge_change_feed(timestamptz) to mep_app;

comment on function plt.purge_change_feed(timestamptz) is 'Xóa dòng plt.change_feed của mọi tenant có changed_at < p_before và nâng plt.change_feed_horizon.purged_through của từng tenant có dòng bị xóa lên seq lớn nhất đã xóa của tenant đó (không bao giờ lùi); trả số dòng đã xóa (0 nếu không có dòng nào quá hạn); SECURITY DEFINER chủ mep_cross_tenant (bỏ qua RLS), chỉ mep_app được gọi (ADR 0016, ADR 0017)';

reset role;

comment on function plt.change_feed_assign_seq() is 'Constraint trigger after insert, deferred, trên plt.change_feed: lúc commit lấy khóa advisory theo tenant rồi cấp seq từ plt.change_feed_seq, nên trong một tenant seq tăng đúng theo thứ tự commit; không gán được seq thì làm hỏng commit (ADR 0017)';

comment on sequence plt.change_feed_seq is 'Nguồn seq của plt.change_feed, cấp lúc commit bởi plt.change_feed_assign_seq; phải giữ cache 1 no cycle: phiên giữ trước một khối giá trị làm seq không còn theo thứ tự commit (ADR 0017)';

comment on table plt.change_feed is 'Change feed: mỗi dòng là một thay đổi (topic, entity_id) của một tenant, ghi cùng transaction với chứng từ (PlatformApi.notifyChange); giao diện hỏi GET /api/updates?since=seq. seq do trigger cấp lúc commit nên tăng đúng thứ tự commit trong một tenant. Không phải bảng chỉ thêm: dòng được sửa đúng một lần (gán seq, ứng dụng chỉ có quyền sửa cột seq) bởi trigger, không có người dùng cùng sửa nên không cần version/updated_*; xóa chỉ do hàm plt.purge_change_feed sau mep.change-feed.retention (ADR 0007, ADR 0017)';
comment on column plt.change_feed.seq is 'Phiên bản của dòng: null từ lúc insert tới lúc commit, rồi do trigger plt.change_feed_assign_seq cấp từ plt.change_feed_seq; trong một tenant seq lớn hơn <=> commit muộn hơn; có thể có khoảng trống';
comment on column plt.change_feed.topic is 'Loại đối tượng đã đổi, dạng <module>.<bảng> (cùng dạng aggregate_type của outbox), ví dụ sal.sales_order; giao diện tải lại màn hình theo topic';
comment on column plt.change_feed.entity_id is 'id của đối tượng đã đổi, trong bảng của module nguồn (không khóa ngoại); change feed chỉ mang id, không mang dữ liệu';
comment on column plt.change_feed.changed_at is 'Thời điểm gọi notifyChange theo bean Clock (không phải lúc commit); hàm dọn tính hạn lưu theo cột này';
comment on column plt.change_feed.changed_by is 'Người dùng của phiên đã gọi notifyChange; TenantContext.SYSTEM_USER_ID cho job và handler outbox';

comment on table plt.change_feed_horizon is 'Mốc dọn change feed theo tenant: một dòng cho mỗi tenant từng có dòng bị dọn. Dòng plt.change_feed của tenant có seq > purged_through chưa từng bị dọn; người đọc có since nhỏ hơn mốc phải tải lại (reset). Chỉ hàm plt.purge_change_feed ghi (ứng dụng chỉ đọc); không có version/created_*/updated_* vì chỉ một luồng của job ghi (ADR 0017)';
comment on column plt.change_feed_horizon.id is 'Khóa chính do hàm dọn sinh bằng gen_random_uuid() (UUID v4): bảng nhỏ, một dòng mỗi tenant';
comment on column plt.change_feed_horizon.tenant_id is 'Tenant của mốc; duy nhất, một dòng mỗi tenant';
comment on column plt.change_feed_horizon.purged_through is 'seq lớn nhất đã dọn của tenant, không bao giờ giảm; người đọc có since nhỏ hơn giá trị này phải reset';
comment on column plt.change_feed_horizon.purged_at is 'p_before của lần dọn gần nhất có xóa dòng của tenant (mốc hạn lưu đã áp dụng)';
