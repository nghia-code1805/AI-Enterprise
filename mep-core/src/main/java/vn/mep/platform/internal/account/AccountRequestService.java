package vn.mep.platform.internal.account;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.internal.iam.AccessErrorCode;
import vn.mep.platform.internal.iam.AdminGuard;
import vn.mep.platform.internal.iam.AppUser;
import vn.mep.platform.internal.iam.AppUserRepository;
import vn.mep.platform.internal.iam.AppUserStatus;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.TenantContext;

/**
 * Yêu cầu tài khoản của tenant mình (ADR 0024): quản trị doanh nghiệp gửi yêu cầu tạo hoặc khóa tài khoản, đội vận hành xử lý
 * (xem {@link AccountRequestOperatorService}). Quyền kiểm ở đây bằng {@code @PreAuthorize}; mọi phương thức chạy trong transaction
 * của tenant. Lõi không tạo tài khoản Keycloak: yêu cầu chỉ nằm trong hàng đợi cho tới khi bên vận hành báo xong.
 * <p>
 * Khóa tài khoản đặt hồ sơ {@code DISABLED} <b>ngay</b> (quyền mất trong vòng cache quyền, sớm hơn lúc khóa ở Keycloak); yêu cầu
 * ở hàng đợi để bên vận hành khóa tài khoản Keycloak song song.
 */
@Service
public class AccountRequestService {

    private static final String CREATE = "platform.account-request:create";

    private static final Pattern USERNAME = Pattern.compile("^[A-Za-z0-9._@-]{3,100}$");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s,;]+@[^@\\s,;]+\\.[^@\\s,;]+$");
    /** Ký tự điều khiển và định dạng (xuống dòng, tab, NUL, đảo chiều chữ…): không có chỗ trong tên hay email. */
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}\\p{Cf}]");

    private static final int MAX_EMAIL_LENGTH = 254;
    private static final int MAX_DISPLAY_NAME_LENGTH = 200;
    private static final Set<AccountRequestStatus> OPEN =
            EnumSet.of(AccountRequestStatus.PENDING, AccountRequestStatus.CLAIMED);

    private final AccountRequestRepository requests;
    private final AppUserRepository users;
    private final JdbcClient jdbc;
    private final int maxOpen;
    private final AdminGuard guard;

    AccountRequestService(
            AccountRequestRepository requests,
            AppUserRepository users,
            JdbcClient jdbc,
            @Value("${mep.account-requests.max-open:200}") int maxOpen,
            AdminGuard guard) {
        this.requests = requests;
        this.users = users;
        this.jdbc = jdbc;
        this.maxOpen = maxOpen;
        this.guard = guard;
    }

    /** Kết quả của một dòng khi nhập CSV. */
    public enum LineOutcome {

        /** Đã tạo yêu cầu. */
        CREATED,

        /** Dòng sai (số cột, tên đăng nhập, email hay tên hiển thị): không tạo. */
        INVALID,

        /** Đã có yêu cầu đang mở cho tên đăng nhập này (trong hàng đợi hoặc ở dòng trước của tệp). */
        DUPLICATE,

        /** Vượt giới hạn số yêu cầu đang chờ của doanh nghiệp. */
        LIMIT
    }

    /** Một dòng kết quả: số dòng trong tệp, tên đăng nhập đã đọc và, khi không tạo được, lý do bằng tiếng Việt. */
    public record LineResult(
            int line,
            @Nullable String username,
            LineOutcome outcome,
            @Nullable String problem) {}

    /** Kết quả cả lần nhập. */
    public record ImportSummary(int created, int rejected, List<LineResult> lines) {}

    // ---------------------------------------------------------------- đọc

    @PreAuthorize("hasAuthority('platform.account-request:read')")
    @Transactional(readOnly = true)
    public Page<AccountRequest> page(@Nullable AccountRequestStatus status, Pageable pageable) {
        return status == null ? requests.findAll(pageable) : requests.findByStatus(status, pageable);
    }

    @PreAuthorize("hasAuthority('platform.account-request:read')")
    @Transactional(readOnly = true)
    public AccountRequest get(UUID id) {
        return requests.findById(id)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy yêu cầu " + id));
    }

    // ---------------------------------------------------------------- gửi yêu cầu

    /** Gửi yêu cầu tạo tài khoản cho một người. */
    @PreAuthorize("hasAuthority('platform.account-request:create')")
    @Transactional
    public AccountRequest requestCreate(String username, String email, String displayName) {
        guard.requireWholeTenant(CREATE);
        String name = username.strip();
        String mail = email.strip();
        String display = displayName.strip();
        List<FieldViolation> problems = validate(name, mail, display);
        if (!problems.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION, "Yêu cầu tài khoản không hợp lệ.", problems);
        }
        lockQueue();
        requireRoom(1);
        if (requests.existsOpenCreate(name)) {
            throw duplicate(name);
        }
        return requests.saveAndFlush(AccountRequest.createUser(name, mail, display));
    }

    /**
     * Gửi yêu cầu khóa tài khoản của một người dùng: hồ sơ được đặt {@code DISABLED} ngay, yêu cầu chờ bên vận hành khóa tài khoản
     * ở Keycloak. Không tự khóa chính mình.
     */
    @PreAuthorize("hasAuthority('platform.account-request:create')")
    @Transactional
    public AccountRequest requestDisable(UUID userId) {
        guard.requireWholeTenant(CREATE);
        AppUser user = userOf(userId);
        if (userId.equals(CurrentUser.require().userId())) {
            throw new BusinessException(AccessErrorCode.SELF_DISABLE, "Bạn không thể khóa chính tài khoản của mình");
        }
        lockQueue();
        requireRoom(1);
        if (requests.existsOpen(AccountRequestType.DISABLE_USER, userId)) {
            throw new BusinessException(
                    AccountRequestErrorCode.ACCOUNT_REQUEST_DUPLICATE,
                    "Đã có yêu cầu khóa tài khoản của người dùng này đang chờ xử lý");
        }
        guard.keepAnAdministrator(() -> {
            user.changeStatus(AppUserStatus.DISABLED);
            return users.saveAndFlush(user);
        });
        return requests.saveAndFlush(AccountRequest.disableUser(userId));
    }

    /**
     * Gửi yêu cầu mở lại tài khoản của một người dùng: hồ sơ hoạt động lại ngay cùng các vai trò cũ, người đó đăng nhập được khi bên vận
     * hành mở tài khoản ở Keycloak. Còn yêu cầu khóa chưa xử lý xong thì phải đợi, để hai việc không bị làm ngược thứ tự; chiều ngược
     * lại thì khóa luôn được nhận ngay.
     */
    @PreAuthorize("hasAuthority('platform.account-request:create')")
    @Transactional
    public AccountRequest requestEnable(UUID userId) {
        guard.requireWholeTenant(CREATE);
        AppUser user = userOf(userId);
        lockQueue();
        requireRoom(1);
        if (requests.existsOpen(AccountRequestType.ENABLE_USER, userId)) {
            throw new BusinessException(
                    AccountRequestErrorCode.ACCOUNT_REQUEST_DUPLICATE,
                    "Đã có yêu cầu mở lại tài khoản của người dùng này đang chờ xử lý");
        }
        if (requests.existsOpen(AccountRequestType.DISABLE_USER, userId)) {
            throw new BusinessException(
                    AccountRequestErrorCode.ACCOUNT_REQUEST_DUPLICATE,
                    "Yêu cầu khóa tài khoản của người dùng này chưa xử lý xong; hãy đợi xong rồi gửi yêu cầu mở lại");
        }
        user.changeStatus(AppUserStatus.ACTIVE);
        users.saveAndFlush(user);
        return requests.saveAndFlush(AccountRequest.enableUser(userId));
    }

    private AppUser userOf(UUID userId) {
        return users.findById(userId)
                .orElseThrow(
                        () -> new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy người dùng " + userId));
    }

    /**
     * Nhập nhiều yêu cầu tạo tài khoản từ thân CSV (cột {@code username,email,display_name}). Mỗi dòng độc lập: dòng sai hoặc trùng
     * không chặn dòng khác; kết quả từng dòng trả về. Lỗi cấu trúc cả tệp là {@code MEP-API-VALIDATION}.
     */
    @PreAuthorize("hasAuthority('platform.account-request:create')")
    @Transactional
    public ImportSummary importCsv(byte[] body) {
        guard.requireWholeTenant(CREATE);
        List<AccountCsv.Row> rows = AccountCsv.parse(body);
        lockQueue();
        long open = requests.countByStatusIn(OPEN);
        Set<String> seen = new HashSet<>();
        List<LineResult> results = new ArrayList<>();
        List<AccountRequest> toSave = new ArrayList<>();
        for (AccountCsv.Row row : rows) {
            results.add(importRow(row, open + toSave.size(), seen, toSave));
        }
        requests.saveAllAndFlush(toSave);
        int created = toSave.size();
        return new ImportSummary(created, results.size() - created, List.copyOf(results));
    }

    private LineResult importRow(
            AccountCsv.Row row, long openAfterPrevious, Set<String> seen, List<AccountRequest> toSave) {
        List<String> cells = row.cells();
        if (cells.size() != AccountCsv.HEADER.size()) {
            return new LineResult(
                    row.line(),
                    null,
                    LineOutcome.INVALID,
                    "Cần đúng " + AccountCsv.HEADER.size() + " cột, dòng này có " + cells.size() + ".");
        }
        String username = cells.get(0).strip();
        String email = cells.get(1).strip();
        String displayName = cells.get(2).strip();
        List<FieldViolation> problems = validate(username, email, displayName);
        if (!problems.isEmpty()) {
            return new LineResult(
                    row.line(), username, LineOutcome.INVALID, problems.get(0).message());
        }
        if (!seen.add(username.toLowerCase(Locale.ROOT)) || requests.existsOpenCreate(username)) {
            return new LineResult(
                    row.line(),
                    username,
                    LineOutcome.DUPLICATE,
                    "Đã có yêu cầu đang xử lý cho tên đăng nhập này (hoặc tên bị lặp trong tệp).");
        }
        if (openAfterPrevious + 1 > maxOpen) {
            return new LineResult(
                    row.line(),
                    username,
                    LineOutcome.LIMIT,
                    "Doanh nghiệp có tối đa " + maxOpen + " yêu cầu đang chờ xử lý.");
        }
        toSave.add(AccountRequest.createUser(username, email, displayName));
        return new LineResult(row.line(), username, LineOutcome.CREATED, null);
    }

    // ---------------------------------------------------------------- kiểm tra

    /**
     * Khóa hàng đợi của tenant hiện tại tới hết transaction: đếm yêu cầu mở, kiểm trùng rồi chèn là đọc-rồi-ghi, nên hai request đồng
     * thời của cùng tenant (transaction READ COMMITTED riêng của {@code Idempotency-Key}) có thể cùng thấy "còn chỗ" và cùng chèn, làm
     * vượt giới hạn hoặc đụng chỉ mục duy nhất ra lỗi toàn vẹn thay vì {@code ACCOUNT_REQUEST_DUPLICATE}.
     */
    private void lockQueue() {
        jdbc.sql("select pg_advisory_xact_lock(hashtext('plt.account_request'), hashtext(cast(:tenant as text)))")
                .param("tenant", TenantContext.requireTenantId())
                .query(resultSet -> {});
    }

    private void requireRoom(int adding) {
        if (requests.countByStatusIn(OPEN) + adding > maxOpen) {
            throw new BusinessException(
                    AccountRequestErrorCode.ACCOUNT_REQUEST_LIMIT,
                    "Doanh nghiệp có tối đa " + maxOpen
                            + " yêu cầu tài khoản đang chờ xử lý; chờ bên vận hành xử lý bớt");
        }
    }

    private static BusinessException duplicate(String username) {
        return new BusinessException(
                AccountRequestErrorCode.ACCOUNT_REQUEST_DUPLICATE,
                "Đã có yêu cầu đang xử lý cho tên đăng nhập \"" + username + "\"");
    }

    private static List<FieldViolation> validate(String username, String email, String displayName) {
        List<FieldViolation> problems = new ArrayList<>();
        if (!USERNAME.matcher(username).matches()) {
            problems.add(new FieldViolation(
                    "username", "Tên đăng nhập gồm chữ, số, dấu chấm, gạch dưới, gạch ngang, @; từ 3 đến 100 ký tự."));
        }
        if (email.length() > MAX_EMAIL_LENGTH
                || CONTROL.matcher(email).find()
                || !EMAIL.matcher(email).matches()) {
            problems.add(new FieldViolation("email", "Email không hợp lệ (tối đa " + MAX_EMAIL_LENGTH + " ký tự)."));
        }
        if (displayName.isEmpty()
                || displayName.length() > MAX_DISPLAY_NAME_LENGTH
                || CONTROL.matcher(displayName).find()) {
            problems.add(new FieldViolation(
                    "displayName",
                    "Tên hiển thị không được trống, tối đa " + MAX_DISPLAY_NAME_LENGTH
                            + " ký tự và không chứa ký tự điều khiển (xuống dòng, tab…)."));
        }
        return problems;
    }
}
