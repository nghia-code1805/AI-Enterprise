package vn.mep.platform.internal.importing;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.internal.importing.ImportRowStore.CellIssue;
import vn.mep.platform.internal.importing.ImportRowStore.StoredRow;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportTarget;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.platform.kernel.TextSearch;

/**
 * Nhập danh mục hàng loạt (ADR 0030, mục 11 đặc tả): tải mẫu, nạp tệp vào vùng tạm và kiểm từng dòng, xem lỗi, ghi chính thức hoặc
 * hủy. Quyền của chức năng ({@code platform.import-batch:*}) kiểm ở đây; quyền tạo của từng loại danh mục kiểm ở {@link ImportTarget}
 * khi kiểm và ghi, nên người chỉ có quyền nhập mà không có quyền tạo khách hàng không nhập được khách hàng. Xem cũng vậy: loại và lô
 * nhập của loại mà người xem không có quyền tạo thì coi như không có, để tên tệp lương, nhân sự không lộ sang bộ phận khác.
 * <p>
 * Nạp lại cùng một tệp bị từ chối khi lô cũ còn {@code STAGED} hoặc đã {@code COMMITTED} (mã băm nội dung, mục 11.3); hủy lô thì nạp
 * lại được. Ghi chính thức kiểm lại toàn bộ dòng một lần nữa (dữ liệu có thể đổi từ lúc nạp), rồi ghi cả lô trong một transaction.
 */
@Service
public class ImportService {

    /** Số lỗi nêu trong thân lỗi khi ghi bị từ chối; đủ xem, phần còn lại ở tệp lỗi. */
    private static final int MAX_VIOLATIONS = 20;

    private final Map<String, ImportTarget> targets;
    private final ImportBatchRepository batches;
    private final ImportRowStore rows;
    private final JdbcClient jdbc;
    private final Clock clock;
    private final int maxRows;
    private final int maxOpen;
    private final long maxBytes;

    ImportService(
            List<ImportTarget> targets,
            ImportBatchRepository batches,
            ImportRowStore rows,
            JdbcClient jdbc,
            Clock clock,
            @Value("${mep.imports.max-rows:2000}") int maxRows,
            @Value("${mep.imports.max-open-batches:20}") int maxOpen,
            @Value("${mep.imports.max-bytes:10485760}") long maxBytes) {
        Map<String, ImportTarget> byKind = new LinkedHashMap<>();
        for (ImportTarget target : targets) {
            if (byKind.put(target.kind(), target) != null) {
                throw new IllegalStateException("Hai ImportTarget cùng loại " + target.kind());
            }
        }
        this.targets = byKind;
        this.batches = batches;
        this.rows = rows;
        this.jdbc = jdbc;
        this.clock = clock;
        this.maxRows = maxRows;
        this.maxOpen = maxOpen;
        this.maxBytes = maxBytes;
    }

    /** Cỡ tối đa của tệp nhập (byte): controller chặn trước khi đọc thân. */
    public long maxBytes() {
        return maxBytes;
    }

    // ---------------------------------------------------------------- mẫu và đọc

    /** Các loại danh mục mà người đang đăng nhập nhập được, theo thứ tự cài đặt. */
    @PreAuthorize("hasAuthority('platform.import-batch:read')")
    public List<KindInfo> kinds() {
        return targets.values().stream()
                .filter(ImportService::permitted)
                .map(t -> new KindInfo(t.kind(), t.displayName(), t.maxRows().orElse(maxRows), t.columns()))
                .toList();
    }

    /** Một loại danh mục nhập được; {@code maxRows} là số dòng tối đa của một tệp. */
    public record KindInfo(String kind, String displayName, int maxRows, List<ImportColumn> columns) {}

    @PreAuthorize("hasAuthority('platform.import-batch:read')")
    public byte[] template(String kind, ImportFormat format) {
        return ImportTemplates.template(format, target(kind).columns());
    }

    @PreAuthorize("hasAuthority('platform.import-batch:read')")
    @Transactional(readOnly = true)
    public Page<ImportBatch> page(@Nullable String kind, @Nullable ImportBatchStatus status, Pageable pageable) {
        Set<String> kinds = targets.values().stream()
                .filter(ImportService::permitted)
                .map(ImportTarget::kind)
                .collect(Collectors.toSet());
        Specification<ImportBatch> visible =
                (root, query, cb) -> root.get("kind").in(kinds);
        return batches.findAll(
                visible.and(TextSearch.equal("kind", kind)).and(TextSearch.equal("status", status)), pageable);
    }

    @PreAuthorize("hasAuthority('platform.import-batch:read')")
    @Transactional(readOnly = true)
    public ImportBatch get(UUID id) {
        return visible(load(id));
    }

    /** Các lỗi từng dòng của lô còn ở vùng tạm, theo trang; cùng nội dung với {@link #errorFile}. */
    @PreAuthorize("hasAuthority('platform.import-batch:read')")
    @Transactional(readOnly = true)
    public Page<CellIssue> issues(UUID id, Pageable pageable) {
        stagedContent(id);
        return rows.issues(id, pageable);
    }

    /** Tệp lỗi (CSV) của lô còn ở vùng tạm: mỗi lỗi một dòng kèm các ô gốc. */
    @PreAuthorize("hasAuthority('platform.import-batch:read')")
    @Transactional(readOnly = true)
    public byte[] errorFile(UUID id) {
        ImportTarget target = stagedContent(id);
        List<StoredRow> stored = rows.load(id);
        List<ImportIssue> issues = new ArrayList<>();
        List<ImportRecord> records = new ArrayList<>();
        for (StoredRow row : stored) {
            records.add(row.record());
            issues.addAll(row.issues());
        }
        return ImportTemplates.errorFile(target.columns(), records, issues);
    }

    // ---------------------------------------------------------------- nạp, ghi, hủy

    /**
     * Kiểm quyền nạp tệp của loại {@code kind} **trước khi đọc thân tệp**: tệp tới 10 MiB, người không có quyền không được làm máy chủ
     * đệm nó. Cần quyền nhập và quyền tạo của loại danh mục; loại không có thì 400.
     */
    @PreAuthorize("hasAuthority('platform.import-batch:create')")
    public void authorizeStage(String kind) {
        target(kind).authorize();
    }

    /**
     * Nạp tệp vào vùng tạm và kiểm từng dòng. Lỗi của từng dòng không làm hỏng việc nạp: lô được tạo kèm số dòng lỗi và tệp lỗi;
     * chỉ lỗi cấu trúc cả tệp (không đọc được, sai tiêu đề, quá nhiều dòng) mới bị từ chối.
     */
    @PreAuthorize("hasAuthority('platform.import-batch:create')")
    @Transactional
    public ImportBatch stage(String kind, String fileName, ImportFormat format, byte[] body) {
        ImportTarget target = target(kind);
        if (body.length == 0) {
            throw new BusinessException(ImportErrorCode.IMPORT_FILE_INVALID, "Tệp rỗng.");
        }
        // Khóa theo tenant trước khi đếm lô mở và tra mã băm: hai lần tải song song (bấm đúp, gửi lại sau khi mất mạng;
        // đường này không
        // có Idempotency-Key) xếp hàng, người sau thấy lô của người trước và nhận DUPLICATE-FILE thay vì vi phạm chỉ
        // mục duy nhất.
        jdbc.sql("select pg_advisory_xact_lock(hashtext('plt.import_batch'), hashtext(cast(:tenant as text)))")
                .param("tenant", TenantContext.requireTenantId())
                .query()
                .singleRow();
        if (batches.countByStatus(ImportBatchStatus.STAGED) >= maxOpen) {
            throw new BusinessException(
                    ImportErrorCode.IMPORT_TOO_MANY_OPEN,
                    "Doanh nghiệp đang có " + maxOpen
                            + " lô nhập chưa ghi, tính cả các bộ phận khác; ghi hoặc hủy bớt rồi nạp tiếp.");
        }
        String hash = sha256(body);
        batches.findFirstByKindAndContentHashAndStatusIn(
                        kind, hash, EnumSet.of(ImportBatchStatus.STAGED, ImportBatchStatus.COMMITTED))
                .ifPresent(existing -> {
                    throw new BusinessException(
                            ImportErrorCode.IMPORT_DUPLICATE_FILE,
                            "Tệp này đã được nạp ở lô " + existing.requireId() + " (" + existing.getStatus()
                                    + "). Hủy lô đó nếu muốn nạp lại.",
                            List.of(new FieldViolation(
                                    "existingBatchId", existing.requireId().toString())));
                });
        List<ImportRecord> records = TabularFile.read(
                body, format, target.columns(), target.maxRows().orElse(maxRows));
        List<ImportIssue> issues = target.validate(records);
        ImportBatch batch = batches.saveAndFlush(
                new ImportBatch(kind, fileName, format, hash, records.size(), distinctRows(issues)));
        rows.insertAll(batch.requireId(), records, issues);
        return batch;
    }

    /**
     * Ghi chính thức: kiểm lại toàn bộ dòng, rồi ghi cả lô. Còn lỗi (từ lúc nạp hoặc phát sinh sau đó) thì từ chối và không đổi gì;
     * người dùng hủy lô, sửa tệp và nạp lại.
     */
    @PreAuthorize("hasAuthority('platform.import-batch:post')")
    @Transactional
    public ImportBatch commit(UUID id, long expectedVersion) {
        ImportBatch batch = batches.findForUpdate(id).orElseThrow(() -> notFound(id));
        ETags.requireVersion(batch, expectedVersion);
        requireStaged(batch);
        // Người ghi phải là người đã tải tệp lên: khách hàng, nhà cung cấp nhập vào DRAFT mang created_by là người ghi,
        // và việc duyệt
        // (ADR 0028) từ chối người tạo; nếu người khác ghi thì người soạn tệp tự duyệt được dữ liệu mình soạn.
        if (!CurrentUser.require().userId().equals(batch.getCreatedBy())) {
            throw new BusinessException(
                    CommonErrorCode.FORBIDDEN, "Chỉ người đã tải tệp lên mới ghi chính thức được lô này.");
        }
        if (batch.getErrorRows() > 0) {
            throw hasErrors(batch.getErrorRows(), List.of());
        }
        ImportTarget target = target(batch.getKind());
        List<ImportRecord> records =
                rows.load(id).stream().map(StoredRow::record).toList();
        List<ImportIssue> issues = target.validate(records);
        if (!issues.isEmpty()) {
            throw hasErrors(distinctRows(issues), issues);
        }
        target.commit(records);
        rows.deleteAll(id);
        batch.markCommitted(CurrentUser.require().userId(), clock.instant());
        return batches.saveAndFlush(batch);
    }

    /** Hủy lô còn ở vùng tạm: xóa các dòng; nạp lại cùng tệp được. Người khác cùng quyền tạo của loại cũng hủy được. */
    @PreAuthorize("hasAuthority('platform.import-batch:cancel')")
    @Transactional
    public ImportBatch cancel(UUID id, long expectedVersion) {
        ImportBatch batch = visible(batches.findForUpdate(id).orElseThrow(() -> notFound(id)));
        ETags.requireVersion(batch, expectedVersion);
        requireStaged(batch);
        rows.deleteAll(id);
        batch.markCancelled();
        return batches.saveAndFlush(batch);
    }

    // ---------------------------------------------------------------- nội bộ

    private ImportTarget target(String kind) {
        ImportTarget target = targets.get(kind);
        if (target == null) {
            throw new BusinessException(
                    ImportErrorCode.IMPORT_UNKNOWN_KIND,
                    "Không nhập hàng loạt được loại \"" + kind + "\". Các loại có: "
                            + String.join(", ", targets.keySet()) + ".",
                    List.of(new FieldViolation("kind", "không có trong danh sách")));
        }
        return target;
    }

    /** Người đang đăng nhập có quyền tạo của loại hay không. */
    private static boolean permitted(ImportTarget target) {
        try {
            target.authorize();
            return true;
        } catch (AccessDeniedException e) {
            return false;
        } catch (AuthenticationException e) {
            // Giữ quyền nhưng cần xác thực hai lớp (ADR 0023): vẫn thấy loại này, tải tệp lên mới phải xác thực.
            return true;
        }
    }

    /** Lô thuộc loại mà người xem không có quyền tạo thì như không có. */
    private ImportBatch visible(ImportBatch batch) {
        ImportTarget target = targets.get(batch.getKind());
        if (target == null || !permitted(target)) {
            throw notFound(batch.requireId());
        }
        return batch;
    }

    /**
     * Loại của lô còn ở vùng tạm, khi người xem đọc được nội dung các dòng: các ô gốc mang tên, mã số thuế, địa chỉ, tiền lương nên cần
     * đúng quyền tạo của loại, kể cả xác thực hai lớp.
     */
    private ImportTarget stagedContent(UUID id) {
        ImportBatch batch = visible(load(id));
        requireStaged(batch);
        ImportTarget target = target(batch.getKind());
        target.authorize();
        return target;
    }

    private ImportBatch load(UUID id) {
        return batches.findById(id).orElseThrow(() -> notFound(id));
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy lô nhập " + id);
    }

    private static void requireStaged(ImportBatch batch) {
        if (batch.getStatus() != ImportBatchStatus.STAGED) {
            throw new BusinessException(
                    ImportErrorCode.IMPORT_NOT_STAGED,
                    "Lô nhập đã " + (batch.getStatus() == ImportBatchStatus.COMMITTED ? "ghi chính thức" : "hủy")
                            + ", không còn ở vùng tạm.");
        }
    }

    private static BusinessException hasErrors(int errorRows, List<ImportIssue> issues) {
        List<FieldViolation> violations = issues.stream()
                .limit(MAX_VIOLATIONS)
                .map(i -> new FieldViolation(
                        "rows[" + i.rowNo() + "]" + (i.column().isEmpty() ? "" : "." + i.column()), i.message()))
                .toList();
        return new BusinessException(
                ImportErrorCode.IMPORT_HAS_ERRORS,
                "Lô còn " + errorRows + " dòng lỗi nên chưa ghi được. Tải tệp lỗi, sửa tệp rồi hủy lô này và nạp lại.",
                violations);
    }

    private static int distinctRows(List<ImportIssue> issues) {
        return (int) issues.stream().map(ImportIssue::rowNo).distinct().count();
    }

    private static String sha256(byte[] body) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM không có SHA-256", e);
        }
    }

    /** Tên tệp hiển thị: bỏ đường dẫn và ký tự điều khiển, tối đa 255 ký tự. */
    static String cleanFileName(@Nullable String raw, ImportFormat format) {
        String name = raw == null ? "" : raw;
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.replaceAll("\\p{Cntrl}", "").strip();
        if (name.isEmpty()) {
            name = "import." + format.name().toLowerCase(java.util.Locale.ROOT);
        }
        return name.length() > 255 ? name.substring(0, 255) : name;
    }
}
