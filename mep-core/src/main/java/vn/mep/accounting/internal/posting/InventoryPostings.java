package vn.mep.accounting.internal.posting;

import java.time.LocalDate;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.masterdata.AccountingGroup;
import vn.mep.platform.PlatformApi;

/**
 * Phía hạch toán của tồn kho cho màn đối chiếu (thiết kế GĐ 2 D-18): tài khoản của từng nhóm hạch toán và những sự kiện làm đổi các
 * tài khoản đó mà sổ cái chưa có. Suy ra từ {@link DefaultPostingRules}, nên thêm quy tắc mới đụng tài khoản tồn kho thì tự vào đây.
 */
@Component
public class InventoryPostings {

    /** Tài khoản hàng gửi đi bán: hàng ở kho gửi bán nằm ở đây thay cho tài khoản của nhóm. */
    public static final String CONSIGNMENT_ACCOUNT = "157";

    /** Khóa của nhóm trong {@code byGroup} của sự kiện kho. */
    private static final Map<AccountingGroup, String> GROUP_FIELDS = Map.of(
            AccountingGroup.RAW_MATERIAL, "rawMaterial",
            AccountingGroup.SEMI_FINISHED, "semiFinished",
            AccountingGroup.FINISHED_GOODS, "finishedGoods",
            AccountingGroup.MERCHANDISE, "merchandise",
            AccountingGroup.TOOLS, "tools");

    /** Bút toán lấy từ bút toán gốc nên không có quy tắc mặc định để suy ra tài khoản (ADR 0067). */
    private static final String GOODS_INVOICE_REVERSAL = "PUR-INV-REV";

    private final PostingEventRepository events;
    private final ObjectProvider<PostingEventHandler> handlers;
    private final PlatformApi platform;

    InventoryPostings(
            PostingEventRepository events, ObjectProvider<PostingEventHandler> handlers, PlatformApi platform) {
        this.events = events;
        this.handlers = handlers;
        this.platform = platform;
    }

    /**
     * Sự kiện kho mà sổ cái chưa có.
     *
     * @param waiting sự kiện bộ hạch toán chưa nhận, mọi ngày (outbox không mang ngày chứng từ)
     * @param errors  sự kiện ở hàng đợi lỗi có ngày không sau ngày đối chiếu
     * @param ignored sự kiện kế toán đã bỏ qua có ngày không sau ngày đối chiếu: chênh lệch phải bù bằng phiếu kế toán
     */
    public record Unposted(long waiting, long errors, long ignored) {}

    /** Tài khoản cấp 1 của nhóm hạch toán lưu kho. */
    public static String accountOf(AccountingGroup group) {
        return account(fieldOf(group));
    }

    static String fieldOf(AccountingGroup group) {
        String field = GROUP_FIELDS.get(group);
        if (field == null) {
            throw new IllegalStateException("Nhóm " + group + " không có tài khoản tồn kho.");
        }
        return field;
    }

    /** Mọi tài khoản cấp 1 chứa giá trị tồn kho, tăng dần. */
    public static Set<String> accounts() {
        Set<String> accounts = new TreeSet<>();
        GROUP_FIELDS.values().forEach(field -> accounts.add(account(field)));
        accounts.add(CONSIGNMENT_ACCOUNT);
        return accounts;
    }

    /** Sự kiện kho chưa vào sổ cái tính tới {@code asOf}; gọi trong transaction của người gọi. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Unposted unposted(LocalDate asOf) {
        Set<String> codes = new TreeSet<>(DefaultPostingRules.codesTouching(accounts()));
        codes.add(GOODS_INVOICE_REVERSAL);
        return unposted(asOf, codes);
    }

    /**
     * Như {@link #unposted(LocalDate)}, thêm sự kiện ghi chi phí sản xuất: dòng cố định ở 621, 622, 627 và các loại mà tài khoản chi phí
     * đi theo sự kiện (hóa đơn dịch vụ, xuất dùng chung, bảng lương). Cho chứng từ giá thành.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Unposted unpostedCosts(LocalDate asOf) {
        Set<String> accounts = accounts();
        accounts.addAll(List.of("621", "622", "627"));
        Set<String> codes = new TreeSet<>(DefaultPostingRules.codesTouching(accounts));
        codes.addAll(List.of(
                GOODS_INVOICE_REVERSAL,
                "PUR-SVC",
                "PUR-SVC-REV",
                "INV-OH",
                "INV-OH-REV",
                "HR-PAY",
                "HR-PAY-REV",
                "HR-INS",
                "HR-INS-REV"));
        return unposted(asOf, codes);
    }

    /**
     * Sự kiện lương và chi lương mà sổ cái chưa có, cho màn đối chiếu lương. Phiếu đảo dùng chung mã với phiếu đảo của nhà cung cấp, khách hàng
     * nên số này có thể gồm cả chúng: báo dư còn hơn báo thiếu.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Unposted unpostedPayroll(LocalDate asOf) {
        return unposted(
                asOf,
                List.of(
                        "HR-PAY",
                        "HR-PAY-REV",
                        "HR-INS",
                        "HR-INS-REV",
                        "FIN-SAL",
                        "FIN-SAL-RET",
                        "FIN-PAY-REV",
                        "FIN-RCV-REV"));
    }

    private Unposted unposted(LocalDate asOf, Collection<String> codes) {
        Map<String, String> handlerByEventType = new LinkedHashMap<>();
        handlers.orderedStream()
                .filter(handler -> codes.contains(handler.eventCode()))
                .forEach(handler -> handlerByEventType.put(handler.eventType(), handler.name()));
        return new Unposted(
                platform.unhandledEventCount(handlerByEventType),
                events.countOf(PostingEventStatus.ERROR, codes, asOf),
                events.countOf(PostingEventStatus.IGNORED, codes, asOf));
    }

    private static String account(String field) {
        return DefaultPostingRules.GROUP_ACCOUNTS.stream()
                .filter(group -> group.field().equals(field))
                .map(DefaultPostingRules.GroupAccount::accountCode)
                .findFirst()
                .orElseThrow();
    }
}
