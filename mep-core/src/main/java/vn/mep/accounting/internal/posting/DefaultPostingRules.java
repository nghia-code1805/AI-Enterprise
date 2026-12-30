package vn.mep.accounting.internal.posting;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.finance.PartnerBalances;
import vn.mep.platform.kernel.TenantInitializer;

/**
 * Quy tắc hạch toán mặc định theo TT99 cho tenant mới (ADR 0033, mục 3; ADR 0035): nạp khi khởi tạo tenant
 * ({@link TenantInitializer}, chạy lại không hại: mã sự kiện đã có quy tắc thì bỏ qua). Mỗi loại sự kiện mang bút toán thêm quy
 * tắc của nó vào {@link #DEFAULTS}; tenant đã khởi tạo từ trước khi loại sự kiện đó có thì kế toán thêm quy tắc qua
 * {@code /api/posting-rules} (bước khởi tạo không chạy lại cho tenant đã khởi tạo).
 * <p>
 * Ngày hiệu lực {@link #EFFECTIVE_FROM} đủ xa về trước để phủ mọi chứng từ; đổi tài khoản từ một ngày là thêm quy tắc mới có ngày
 * đó, không sửa quy tắc mặc định.
 */
@Component
class DefaultPostingRules implements TenantInitializer {

    /** Hiệu lực từ đầu thời gian nghiệp vụ: không chứng từ nào có ngày trước đó. */
    static final LocalDate EFFECTIVE_FROM = LocalDate.of(2000, 1, 1);

    /** FIN-RCV: Nợ tài khoản quỹ / Có 131 theo khách hàng, đóng từng phiếu kế toán và hóa đơn bán nêu ở dòng; phần chưa phân bổ là tiền ứng trước. */
    static final DefaultRule FIN_RCV = new DefaultRule(
            "FIN-RCV",
            "Thu tiền khách hàng: Nợ tài khoản quỹ / Có 131 theo khách hàng, đóng công nợ của chứng từ được chỉ đích danh; "
                    + "phần chưa phân bổ nằm lại làm khoản ứng trước bên Có 131 (mục 6)",
            List.of(
                    new PostingRuleLineSpec(
                            PostingSide.DEBIT, null, "cashAccountCode", "amount", null, null, null, null),
                    new PostingRuleLineSpec(
                            PostingSide.CREDIT,
                            "131",
                            null,
                            "line.amount",
                            "journalVoucherLines",
                            PartnerType.CUSTOMER,
                            "customerId",
                            null,
                            "JOURNAL_VOUCHER",
                            "line.settleDocId"),
                    new PostingRuleLineSpec(
                            PostingSide.CREDIT,
                            "131",
                            null,
                            "line.amount",
                            "salesInvoiceLines",
                            PartnerType.CUSTOMER,
                            "customerId",
                            null,
                            "SALES_INVOICE",
                            "line.settleDocId"),
                    new PostingRuleLineSpec(
                            PostingSide.CREDIT,
                            "131",
                            null,
                            "line.amount",
                            "openItemLines",
                            PartnerType.CUSTOMER,
                            "customerId",
                            null,
                            PartnerBalances.OPEN_ITEM,
                            "line.settleDocId"),
                    new PostingRuleLineSpec(
                            PostingSide.CREDIT,
                            "131",
                            null,
                            "unallocatedAmount",
                            null,
                            PartnerType.CUSTOMER,
                            "customerId",
                            null)));

    /** FIN-PAY: Nợ 331 theo nhà cung cấp, đóng từng phiếu kế toán và hóa đơn mua nêu ở dòng (phần chưa phân bổ là tiền ứng trước) / Có tài khoản quỹ. */
    static final DefaultRule FIN_PAY = new DefaultRule(
            "FIN-PAY",
            "Chi tiền nhà cung cấp: Nợ 331 theo nhà cung cấp, đóng công nợ của chứng từ được chỉ đích danh (phiếu kế toán, hóa đơn "
                    + "mua); phần chưa phân bổ "
                    + "nằm lại làm khoản ứng trước bên Nợ 331 / Có tài khoản quỹ (mục 6)",
            List.of(
                    new PostingRuleLineSpec(
                            PostingSide.DEBIT,
                            "331",
                            null,
                            "line.amount",
                            "journalVoucherLines",
                            PartnerType.SUPPLIER,
                            "supplierId",
                            null,
                            "JOURNAL_VOUCHER",
                            "line.settleDocId"),
                    new PostingRuleLineSpec(
                            PostingSide.DEBIT,
                            "331",
                            null,
                            "line.amount",
                            "supplierInvoiceLines",
                            PartnerType.SUPPLIER,
                            "supplierId",
                            null,
                            "SUPPLIER_INVOICE",
                            "line.settleDocId"),
                    new PostingRuleLineSpec(
                            PostingSide.DEBIT,
                            "331",
                            null,
                            "line.amount",
                            "openItemLines",
                            PartnerType.SUPPLIER,
                            "supplierId",
                            null,
                            PartnerBalances.OPEN_ITEM,
                            "line.settleDocId"),
                    new PostingRuleLineSpec(
                            PostingSide.DEBIT,
                            "331",
                            null,
                            "unallocatedAmount",
                            null,
                            PartnerType.SUPPLIER,
                            "supplierId",
                            null),
                    new PostingRuleLineSpec(
                            PostingSide.CREDIT, null, "cashAccountCode", "amount", null, null, null, null)));

    /**
     * Tài khoản của năm nhóm hạch toán lưu kho theo thứ tự khóa của {@code byGroup} (thiết kế GĐ 2 mục 10): 152 nguyên vật liệu,
     * 154 bán thành phẩm [CM: kế toán đối chiếu TT99], 155 thành phẩm, 156 hàng hóa, 153 công cụ dụng cụ. Khóa viết kiểu
     * camelCase vì đường dẫn trường không nhận dấu gạch dưới ({@link FieldPaths}).
     */
    static final List<GroupAccount> GROUP_ACCOUNTS = List.of(
            new GroupAccount("rawMaterial", "152"),
            new GroupAccount("semiFinished", "154"),
            new GroupAccount("finishedGoods", "155"),
            new GroupAccount("merchandise", "156"),
            new GroupAccount("tools", "153"));

    /** Khóa của nhóm trong {@code byGroup} và số hiệu tài khoản của nhóm. */
    record GroupAccount(String field, String accountCode) {}

    /** INV-TRF: Nợ tài khoản của nhóm ở đơn vị đến / Có tài khoản của nhóm ở đơn vị đi. */
    static final DefaultRule INV_TRF = new DefaultRule(
            "INV-TRF",
            "Chuyển kho giữa hai đơn vị: Nợ tài khoản của nhóm hàng ở đơn vị đến / Có tài khoản của nhóm hàng ở đơn vị đi "
                    + "(thiết kế GĐ 2 mục 10)",
            concat(groupLines(PostingSide.DEBIT, "toOrgUnitId"), groupLines(PostingSide.CREDIT, "fromOrgUnitId")));

    /** INV-CSG-OUT: Nợ 157 ở đơn vị đến / Có tài khoản của nhóm ở đơn vị đi. */
    static final DefaultRule INV_CSG_OUT = new DefaultRule(
            "INV-CSG-OUT",
            "Chuyển hàng vào kho gửi bán: Nợ 157 / Có tài khoản của nhóm hàng (ADR 0048, thiết kế GĐ 2 mục 10)",
            concat(
                    List.of(new PostingRuleLineSpec(
                            PostingSide.DEBIT, "157", null, "total", null, null, null, "toOrgUnitId")),
                    groupLines(PostingSide.CREDIT, "fromOrgUnitId")));

    /** INV-CSG-IN: Nợ tài khoản của nhóm ở đơn vị đến / Có 157 ở đơn vị đi. */
    static final DefaultRule INV_CSG_IN = new DefaultRule(
            "INV-CSG-IN",
            "Nhận hàng gửi bán về kho thường: Nợ tài khoản của nhóm hàng / Có 157 (thiết kế GĐ 2 mục 10)",
            concat(
                    groupLines(PostingSide.DEBIT, "toOrgUnitId"),
                    List.of(new PostingRuleLineSpec(
                            PostingSide.CREDIT, "157", null, "total", null, null, null, "fromOrgUnitId"))));

    /** PUR-GR: Nợ tài khoản của nhóm hàng theo giá tạm / Có 3388 theo nhà cung cấp (ADR 0048). */
    static final DefaultRule PUR_GR = new DefaultRule(
            "PUR-GR",
            "Nhận hàng mua: Nợ tài khoản của nhóm hàng theo giá tạm của đơn mua / Có 3388 hàng về chưa có hóa đơn (ADR 0048, "
                    + "thiết kế GĐ 2 mục 10)",
            concat(
                    groupLines(PostingSide.DEBIT, "byGroup", "orgUnitId"),
                    List.of(new PostingRuleLineSpec(
                            PostingSide.CREDIT,
                            "3388",
                            null,
                            "total",
                            null,
                            PartnerType.SUPPLIER,
                            "supplierId",
                            "orgUnitId"))));

    /** PUR-GR-REV: ngược PUR-GR, Nợ 3388 / Có tài khoản của nhóm hàng. */
    static final DefaultRule PUR_GR_REV = new DefaultRule(
            "PUR-GR-REV",
            "Đảo phiếu nhập mua: Nợ 3388 / Có tài khoản của nhóm hàng đúng số của phiếu gốc (thiết kế GĐ 2 mục 10)",
            concat(
                    List.of(new PostingRuleLineSpec(
                            PostingSide.DEBIT,
                            "3388",
                            null,
                            "total",
                            null,
                            PartnerType.SUPPLIER,
                            "supplierId",
                            "orgUnitId")),
                    groupLines(PostingSide.CREDIT, "byGroup", "orgUnitId")));

    /**
     * PUR-INV: Nợ 3388 theo giá tạm, Nợ 1331, Nợ phần giá tăng (tài khoản của nhóm còn tồn và 632 phần đã xuất) / Có 331 theo
     * nhà cung cấp, Có phần giá giảm (ADR 0048, thiết kế GĐ 2 mục 5.3).
     */
    static final DefaultRule PUR_INV = new DefaultRule(
            "PUR-INV",
            "Hóa đơn mua hàng hóa: Nợ 3388 theo giá tạm, Nợ 1331 thuế GTGT được khấu trừ, chênh lệch giá vào tài khoản của nhóm "
                    + "hàng còn tồn và 632 phần đã xuất / Có 331 theo nhà cung cấp (ADR 0048, thiết kế GĐ 2 mục 10)",
            concat(
                    concat(
                            List.of(
                                    new PostingRuleLineSpec(
                                            PostingSide.DEBIT,
                                            "3388",
                                            null,
                                            "grClearing",
                                            null,
                                            PartnerType.SUPPLIER,
                                            "supplierId",
                                            null),
                                    new PostingRuleLineSpec(
                                            PostingSide.DEBIT, "1331", null, "vatAmount", null, null, null, null),
                                    new PostingRuleLineSpec(
                                            PostingSide.DEBIT, "632", null, "cogsIncrease", null, null, null, null)),
                            groupLines(PostingSide.DEBIT, "priceIncreaseByGroup", null)),
                    concat(
                            List.of(
                                    new PostingRuleLineSpec(
                                            PostingSide.CREDIT,
                                            "331",
                                            null,
                                            "payable",
                                            null,
                                            PartnerType.SUPPLIER,
                                            "supplierId",
                                            null),
                                    new PostingRuleLineSpec(
                                            PostingSide.CREDIT, "632", null, "cogsDecrease", null, null, null, null)),
                            groupLines(PostingSide.CREDIT, "priceDecreaseByGroup", null))));

    /** PUR-REVAL: chia lại chênh lệch giá giữa hàng tồn và 632 lúc đảo chứng từ mua. */
    static final DefaultRule PUR_REVAL = new DefaultRule(
            "PUR-REVAL",
            "Chia lại chênh lệch giá lúc đảo chứng từ mua: giữa tài khoản của nhóm hàng còn tồn và 632 của hàng đã xuất (ADR 0068)",
            concat(
                    concat(
                            List.of(new PostingRuleLineSpec(
                                    PostingSide.DEBIT, "632", null, "cogsIncrease", null, null, null, null)),
                            groupLines(PostingSide.DEBIT, "priceIncreaseByGroup", null)),
                    concat(
                            List.of(new PostingRuleLineSpec(
                                    PostingSide.CREDIT, "632", null, "cogsDecrease", null, null, null, null)),
                            groupLines(PostingSide.CREDIT, "priceDecreaseByGroup", null))));

    /** PUR-RET: Nợ 3388 theo giá tạm / Có tài khoản của nhóm hàng theo giá xuất, chênh vào 632. */
    static final DefaultRule PUR_RET = new DefaultRule(
            "PUR-RET",
            "Xuất trả hàng nhà cung cấp: Nợ 3388 theo giá tạm / Có tài khoản của nhóm hàng theo giá xuất kho, phần chênh vào 632 (ADR 0068)",
            concat(
                    List.of(
                            new PostingRuleLineSpec(
                                    PostingSide.DEBIT,
                                    "3388",
                                    null,
                                    "provisional",
                                    null,
                                    PartnerType.SUPPLIER,
                                    "supplierId",
                                    null),
                            new PostingRuleLineSpec(
                                    PostingSide.DEBIT, "632", null, "cogsIncrease", null, null, null, null),
                            new PostingRuleLineSpec(
                                    PostingSide.CREDIT, "632", null, "cogsDecrease", null, null, null, null)),
                    groupLines(PostingSide.CREDIT, "byGroup", null)));

    /**
     * PUR-CN: Nợ 331 đóng hóa đơn gốc / Có 1331, Có 3388 theo giá tạm của hàng trả (chênh vào 632), hoặc Có tài khoản của nhóm và 632 khi
     * giảm giá.
     */
    static final DefaultRule PUR_CN = new DefaultRule(
            "PUR-CN",
            "Giảm công nợ nhà cung cấp: Nợ 331 đóng hóa đơn gốc / Có 1331, Có 3388 theo giá tạm của hàng trả, phần chênh hoặc giảm giá vào "
                    + "632 và tài khoản của nhóm hàng còn tồn (ADR 0068)",
            concat(
                    List.of(
                            new PostingRuleLineSpec(
                                    PostingSide.DEBIT,
                                    "331",
                                    null,
                                    "payable",
                                    null,
                                    PartnerType.SUPPLIER,
                                    "supplierId",
                                    null,
                                    "SUPPLIER_INVOICE",
                                    "invoiceId"),
                            new PostingRuleLineSpec(
                                    PostingSide.DEBIT, "632", null, "cogsIncrease", null, null, null, null),
                            new PostingRuleLineSpec(
                                    PostingSide.CREDIT, "1331", null, "vatAmount", null, null, null, null),
                            new PostingRuleLineSpec(
                                    PostingSide.CREDIT,
                                    "3388",
                                    null,
                                    "grClearing",
                                    null,
                                    PartnerType.SUPPLIER,
                                    "supplierId",
                                    null),
                            new PostingRuleLineSpec(
                                    PostingSide.CREDIT, "632", null, "cogsDecrease", null, null, null, null)),
                    groupLines(PostingSide.CREDIT, "priceDecreaseByGroup", null)));

    /** FIN-SUP-REF: Nợ quỹ / Có 331, đóng khoản nợ âm của chứng từ giảm công nợ được chỉ đích danh. */
    static final DefaultRule FIN_SUP_REF = new DefaultRule(
            "FIN-SUP-REF",
            "Nhà cung cấp hoàn tiền: Nợ tài khoản quỹ / Có 331 theo nhà cung cấp, đóng chứng từ giảm công nợ được chỉ đích danh (ADR 0068)",
            List.of(
                    new PostingRuleLineSpec(
                            PostingSide.DEBIT, null, "cashAccountCode", "amount", null, null, null, null),
                    new PostingRuleLineSpec(
                            PostingSide.CREDIT,
                            "331",
                            null,
                            "line.amount",
                            "creditNoteLines",
                            PartnerType.SUPPLIER,
                            "supplierId",
                            null,
                            "SUPPLIER_CREDIT_NOTE",
                            "line.settleDocId"),
                    new PostingRuleLineSpec(
                            PostingSide.CREDIT,
                            "331",
                            null,
                            "line.amount",
                            "openItemLines",
                            PartnerType.SUPPLIER,
                            "supplierId",
                            null,
                            PartnerBalances.OPEN_ITEM,
                            "line.settleDocId"),
                    new PostingRuleLineSpec(
                            PostingSide.CREDIT,
                            "331",
                            null,
                            "unallocatedAmount",
                            null,
                            PartnerType.SUPPLIER,
                            "supplierId",
                            null)));

    /** FIN-TAX: Nợ tài khoản thuế của từng dòng / Có quỹ (ADR 0071). */
    static final DefaultRule FIN_TAX = new DefaultRule(
            "FIN-TAX",
            "Nộp thuế: Nợ tài khoản thuế 333 của từng dòng / Có tài khoản quỹ (ADR 0071)",
            List.of(
                    new PostingRuleLineSpec(
                            PostingSide.DEBIT, null, "line.accountCode", "line.amount", "taxLines", null, null, null),
                    new PostingRuleLineSpec(
                            PostingSide.CREDIT, null, "cashAccountCode", "amount", null, null, null, null)));

    /** FIN-CUS-REF: Nợ 131 đóng từng khoản đang nợ khách / Có quỹ (ADR 0069). */
    static final DefaultRule FIN_CUS_REF = new DefaultRule(
            "FIN-CUS-REF",
            "Trả tiền cho khách hàng: Nợ 131 theo khách hàng, đóng từng khoản được chỉ đích danh / Có tài khoản quỹ (ADR 0069)",
            List.of(
                    new PostingRuleLineSpec(
                            PostingSide.DEBIT,
                            "131",
                            null,
                            "line.amount",
                            "receiptLines",
                            PartnerType.CUSTOMER,
                            "customerId",
                            null,
                            "RECEIPT",
                            "line.settleDocId"),
                    new PostingRuleLineSpec(
                            PostingSide.DEBIT,
                            "131",
                            null,
                            "line.amount",
                            "salesReturnLines",
                            PartnerType.CUSTOMER,
                            "customerId",
                            null,
                            "SALES_RETURN",
                            "line.settleDocId"),
                    new PostingRuleLineSpec(
                            PostingSide.DEBIT,
                            "131",
                            null,
                            "line.amount",
                            "journalVoucherLines",
                            PartnerType.CUSTOMER,
                            "customerId",
                            null,
                            "JOURNAL_VOUCHER",
                            "line.settleDocId"),
                    new PostingRuleLineSpec(
                            PostingSide.DEBIT,
                            "131",
                            null,
                            "line.amount",
                            "openItemLines",
                            PartnerType.CUSTOMER,
                            "customerId",
                            null,
                            PartnerBalances.OPEN_ITEM,
                            "line.settleDocId"),
                    new PostingRuleLineSpec(
                            PostingSide.CREDIT, null, "cashAccountCode", "amount", null, null, null, null)));

    /**
     * PUR-SVC: Nợ tài khoản chi phí của từng dòng ở đơn vị chịu chi phí, Nợ 1331 / Có 331 (không qua 3388, ADR 0048). Chi phí mua hàng: Nợ tài
     * khoản của nhóm hàng còn tồn, Nợ 632 phần đã xuất (ADR 0068).
     */
    static final DefaultRule PUR_SVC = new DefaultRule(
            "PUR-SVC",
            "Hóa đơn mua dịch vụ: Nợ tài khoản chi phí theo từng dòng, chi phí mua hàng Nợ tài khoản của nhóm hàng và 632, Nợ 1331 thuế GTGT "
                    + "được khấu trừ / Có 331 theo nhà cung cấp (thiết kế GĐ 2 mục 10, ADR 0068)",
            concat(
                    List.of(
                            new PostingRuleLineSpec(
                                    PostingSide.DEBIT,
                                    null,
                                    "line.expenseAccountCode",
                                    "line.amount",
                                    "expenseLines",
                                    null,
                                    null,
                                    "line.expenseOrgUnitId"),
                            new PostingRuleLineSpec(
                                    PostingSide.DEBIT, "632", null, "cogsIncrease", null, null, null, null),
                            new PostingRuleLineSpec(
                                    PostingSide.DEBIT, "1331", null, "vatAmount", null, null, null, null),
                            new PostingRuleLineSpec(
                                    PostingSide.CREDIT,
                                    "331",
                                    null,
                                    "payable",
                                    null,
                                    PartnerType.SUPPLIER,
                                    "supplierId",
                                    null)),
                    groupLines(PostingSide.DEBIT, "landedCostByGroup", null)));

    /** FA-ACQ: Nợ tài khoản nguyên giá của từng tài sản, Nợ 1332 / Có 331; thẻ tạo cùng transaction (D-17). */
    static final DefaultRule FA_ACQ = new DefaultRule(
            "FA-ACQ",
            "Hóa đơn mua tài sản cố định: Nợ tài khoản nguyên giá theo từng tài sản, Nợ 1332 thuế GTGT được khấu trừ / Có 331 theo "
                    + "nhà cung cấp (thiết kế GĐ 2 mục 10)",
            List.of(
                    new PostingRuleLineSpec(
                            PostingSide.DEBIT,
                            null,
                            "line.assetAccountCode",
                            "line.amount",
                            "assetLines",
                            null,
                            null,
                            null),
                    new PostingRuleLineSpec(PostingSide.DEBIT, "1332", null, "vatAmount", null, null, null, null),
                    new PostingRuleLineSpec(
                            PostingSide.CREDIT,
                            "331",
                            null,
                            "payable",
                            null,
                            PartnerType.SUPPLIER,
                            "supplierId",
                            null)));

    /**
     * SAL-DLV: Nợ 632 giá vốn / Có tài khoản của nhóm hàng (xuất từ kho thường) và Có 157 (xuất từ kho hàng gửi bán), ở đơn vị
     * của kho xuất (ADR 0048: giá vốn ghi lúc giao, thiết kế GĐ 2 mục 10).
     */
    static final DefaultRule SAL_DLV = new DefaultRule(
            "SAL-DLV",
            "Giao hàng bán: Nợ 632 giá vốn / Có tài khoản của nhóm hàng, Có 157 phần xuất từ kho hàng gửi bán (ADR 0048, "
                    + "thiết kế GĐ 2 mục 10)",
            concat(
                    List.of(new PostingRuleLineSpec(
                            PostingSide.DEBIT, "632", null, "totalCost", null, null, null, "orgUnitId")),
                    concat(
                            groupLines(PostingSide.CREDIT, "byGroup", "orgUnitId"),
                            List.of(new PostingRuleLineSpec(
                                    PostingSide.CREDIT,
                                    "157",
                                    null,
                                    "consignmentAmount",
                                    null,
                                    null,
                                    null,
                                    "orgUnitId")))));

    /** SAL-DLV-REV: ngược SAL-DLV, Nợ tài khoản của nhóm hàng và 157 / Có 632. */
    static final DefaultRule SAL_DLV_REV = new DefaultRule(
            "SAL-DLV-REV",
            "Đảo phiếu xuất bán: Nợ tài khoản của nhóm hàng, Nợ 157 / Có 632 đúng số của phiếu gốc (thiết kế GĐ 2 mục 10)",
            concat(
                    concat(
                            groupLines(PostingSide.DEBIT, "byGroup", "orgUnitId"),
                            List.of(new PostingRuleLineSpec(
                                    PostingSide.DEBIT,
                                    "157",
                                    null,
                                    "consignmentAmount",
                                    null,
                                    null,
                                    null,
                                    "orgUnitId"))),
                    List.of(new PostingRuleLineSpec(
                            PostingSide.CREDIT, "632", null, "totalCost", null, null, null, "orgUnitId"))));

    /** SAL-INV: Nợ 131 theo khách hàng (một khoản mở mang hạn thu) / Có 511 doanh thu, Có 33311 thuế GTGT đầu ra (ADR 0048). */
    static final DefaultRule SAL_INV = new DefaultRule(
            "SAL-INV",
            "Hóa đơn bán đã phát hành: Nợ 131 theo khách hàng / Có 511 doanh thu sau chiết khấu, Có 33311 thuế GTGT đầu ra (ADR "
                    + "0048, thiết kế GĐ 2 mục 10)",
            List.of(
                    new PostingRuleLineSpec(
                            PostingSide.DEBIT,
                            "131",
                            null,
                            "receivable",
                            null,
                            PartnerType.CUSTOMER,
                            "customerId",
                            null),
                    new PostingRuleLineSpec(PostingSide.CREDIT, "511", null, "revenue", null, null, null, null),
                    new PostingRuleLineSpec(PostingSide.CREDIT, "33311", null, "vatAmount", null, null, null, null)));

    /** SAL-OTH: Nợ 131 theo khách hàng (một khoản mở mang hạn thu) / Có 711 theo dòng, Có 33311 thuế GTGT đầu ra (ADR 0069). */
    static final DefaultRule SAL_OTH = new DefaultRule(
            "SAL-OTH",
            "Hóa đơn thu nhập khác đã phát hành: Nợ 131 theo khách hàng / Có 711 theo từng dòng, Có 33311 thuế GTGT đầu ra (ADR 0069)",
            List.of(
                    new PostingRuleLineSpec(
                            PostingSide.DEBIT,
                            "131",
                            null,
                            "receivable",
                            null,
                            PartnerType.CUSTOMER,
                            "customerId",
                            null),
                    new PostingRuleLineSpec(
                            PostingSide.CREDIT,
                            null,
                            "line.accountCode",
                            "line.amount",
                            "incomeLines",
                            null,
                            null,
                            null),
                    new PostingRuleLineSpec(PostingSide.CREDIT, "33311", null, "vatAmount", null, null, null, null)));

    /** SAL-RET: Nợ 521, Nợ 33311 / Có 131 theo khách hàng, đóng hóa đơn gốc (ADR 0048). */
    static final DefaultRule SAL_RET = new DefaultRule(
            "SAL-RET",
            "Hàng bán bị trả lại, giảm giá: Nợ 521 giảm doanh thu, Nợ 33311 giảm thuế GTGT đầu ra / Có 131 theo khách hàng, đóng "
                    + "công nợ của hóa đơn gốc (ADR 0048, thiết kế GĐ 2 mục 10)",
            List.of(
                    new PostingRuleLineSpec(PostingSide.DEBIT, "521", null, "revenueReduction", null, null, null, null),
                    new PostingRuleLineSpec(PostingSide.DEBIT, "33311", null, "vatAmount", null, null, null, null),
                    new PostingRuleLineSpec(
                            PostingSide.CREDIT,
                            "131",
                            null,
                            "total",
                            null,
                            PartnerType.CUSTOMER,
                            "customerId",
                            null,
                            "SALES_INVOICE",
                            "invoiceId")));

    /** SAL-RET-GR: Nợ tài khoản của nhóm hàng / Có 632 theo giá vốn của lần giao gốc. */
    static final DefaultRule SAL_RET_GR = new DefaultRule(
            "SAL-RET-GR",
            "Nhập kho hàng bán bị trả lại: Nợ tài khoản của nhóm hàng / Có 632 theo giá vốn lần giao gốc (thiết kế GĐ 2 mục 10)",
            concat(
                    groupLines(PostingSide.DEBIT, "byGroup", "orgUnitId"),
                    List.of(new PostingRuleLineSpec(
                            PostingSide.CREDIT, "632", null, "totalCost", null, null, null, "orgUnitId"))));

    /** SAL-RET-REV: ngược SAL-RET-GR. */
    static final DefaultRule SAL_RET_REV = new DefaultRule(
            "SAL-RET-REV",
            "Đảo phiếu nhập hàng bán bị trả lại: Nợ 632 / Có tài khoản của nhóm hàng đúng số của phiếu gốc (thiết kế GĐ 2 mục 19)",
            concat(
                    List.of(new PostingRuleLineSpec(
                            PostingSide.DEBIT, "632", null, "totalCost", null, null, null, "orgUnitId")),
                    groupLines(PostingSide.CREDIT, "byGroup", "orgUnitId")));

    /** INV-OH: Nợ tài khoản chi phí (hoặc 242) của từng dòng ở đơn vị chịu chi phí / Có tài khoản của nhóm hàng ở đơn vị của kho. */
    static final DefaultRule INV_OH = new DefaultRule(
            "INV-OH",
            "Xuất vật tư, công cụ dụng cụ dùng chung: Nợ tài khoản chi phí hoặc 242 theo từng dòng / Có tài khoản của nhóm hàng "
                    + "(thiết kế GĐ 2 mục 10)",
            concat(List.of(overheadLine(PostingSide.DEBIT)), groupLines(PostingSide.CREDIT, "byGroup", "orgUnitId")));

    /** INV-OH-REV: ngược INV-OH. */
    static final DefaultRule INV_OH_REV = new DefaultRule(
            "INV-OH-REV",
            "Đảo phiếu xuất dùng chung: Nợ tài khoản của nhóm hàng / Có tài khoản chi phí đúng số của phiếu gốc (thiết kế GĐ 2 mục "
                    + "19)",
            concat(groupLines(PostingSide.DEBIT, "byGroup", "orgUnitId"), List.of(overheadLine(PostingSide.CREDIT))));

    /** INV-ADJ: thiếu Nợ 1381 / Có nhóm hàng; thừa Nợ nhóm hàng / Có 3381 [CM]. */
    static final DefaultRule INV_ADJ = new DefaultRule(
            "INV-ADJ",
            "Chênh lệch kiểm kê chờ xử lý: thiếu Nợ 1381 / Có tài khoản của nhóm hàng; thừa Nợ tài khoản của nhóm hàng / Có 3381 "
                    + "(thiết kế GĐ 2 mục 10)",
            concat(
                    concat(
                            List.of(new PostingRuleLineSpec(
                                    PostingSide.DEBIT, "1381", null, "shortageTotal", null, null, null, "orgUnitId")),
                            groupLines(PostingSide.DEBIT, "surplusByGroup", "orgUnitId")),
                    concat(
                            groupLines(PostingSide.CREDIT, "shortageByGroup", "orgUnitId"),
                            List.of(new PostingRuleLineSpec(
                                    PostingSide.CREDIT,
                                    "3381",
                                    null,
                                    "surplusTotal",
                                    null,
                                    null,
                                    null,
                                    "orgUnitId")))));

    /** MFG-ISS: Nợ 621 theo lệnh ở phân xưởng / Có tài khoản của nhóm hàng ở đơn vị của kho. */
    static final DefaultRule MFG_ISS = new DefaultRule(
            "MFG-ISS",
            "Xuất nguyên vật liệu cho lệnh sản xuất: Nợ 621 theo lệnh / Có tài khoản của nhóm hàng (thiết kế GĐ 3 mục 9.8)",
            concat(
                    List.of(orderLine(PostingSide.DEBIT, "621", "workshopId")),
                    groupLines(PostingSide.CREDIT, "byGroup", "orgUnitId")));

    /** MFG-RET: ngược MFG-ISS; dùng cho phiếu trả nguyên vật liệu và đảo phiếu xuất. */
    static final DefaultRule MFG_RET = new DefaultRule(
            "MFG-RET",
            "Trả nguyên vật liệu của lệnh về kho: Nợ tài khoản của nhóm hàng / Có 621 theo lệnh (thiết kế GĐ 3 mục 9.8)",
            concat(
                    groupLines(PostingSide.DEBIT, "byGroup", "orgUnitId"),
                    List.of(orderLine(PostingSide.CREDIT, "621", "workshopId"))));

    /** MFG-RCV: Nợ tài khoản của nhóm hàng / Có 154 theo lệnh, giá tạm tính. */
    static final DefaultRule MFG_RCV = new DefaultRule(
            "MFG-RCV",
            "Nhập kho sản phẩm theo giá tạm tính: Nợ tài khoản của nhóm hàng / Có 154 theo lệnh (thiết kế GĐ 3 mục 9.8)",
            concat(
                    groupLines(PostingSide.DEBIT, "byGroup", "orgUnitId"),
                    List.of(orderLine(PostingSide.CREDIT, "154", "workshopId"))));

    /** MFG-RCV-REV: ngược MFG-RCV. */
    static final DefaultRule MFG_RCV_REV = new DefaultRule(
            "MFG-RCV-REV",
            "Đảo phiếu nhập kho sản phẩm: Nợ 154 theo lệnh / Có tài khoản của nhóm hàng đúng số của phiếu gốc (thiết kế GĐ 3 mục "
                    + "9.8)",
            concat(
                    List.of(orderLine(PostingSide.DEBIT, "154", "workshopId")),
                    groupLines(PostingSide.CREDIT, "byGroup", "orgUnitId")));

    /** MFG-SCR: phế liệu thu hồi giảm chi phí của lệnh, Nợ tài khoản của nhóm hàng / Có 154 theo lệnh. */
    static final DefaultRule MFG_SCR = new DefaultRule(
            "MFG-SCR",
            "Nhập kho phế liệu thu hồi: Nợ tài khoản của nhóm hàng / Có 154 theo lệnh (thiết kế GĐ 3 mục 9.8)",
            concat(
                    groupLines(PostingSide.DEBIT, "byGroup", "orgUnitId"),
                    List.of(orderLine(PostingSide.CREDIT, "154", "workshopId"))));

    /** MFG-SCR-REV: ngược MFG-SCR. */
    static final DefaultRule MFG_SCR_REV = new DefaultRule(
            "MFG-SCR-REV",
            "Đảo phiếu nhập phế liệu: Nợ 154 theo lệnh / Có tài khoản của nhóm hàng đúng số của phiếu gốc (thiết kế GĐ 3 mục 9.8)",
            concat(
                    List.of(orderLine(PostingSide.DEBIT, "154", "workshopId")),
                    groupLines(PostingSide.CREDIT, "byGroup", "orgUnitId")));

    /** Dòng tổng của phiếu kho sản xuất, theo dõi theo lệnh. */
    private static PostingRuleLineSpec orderLine(PostingSide side, String accountCode, String orgUnitField) {
        return new PostingRuleLineSpec(
                side, accountCode, null, "total", null, null, null, orgUnitField, null, null, "productionOrderId");
    }

    /** HR-PAY: chi phí lương theo tài khoản, đơn vị và lệnh / Có 334; chi phí âm nằm bên Có. */
    static final DefaultRule HR_PAY = new DefaultRule(
            "HR-PAY",
            "Lương phải trả: Nợ tài khoản chi phí theo nhóm chi phí của nhân viên, lương sản phẩm vào 622 theo lệnh / Có 334 "
                    + "(thiết kế GĐ 4 mục 7.3)",
            wageLines(PostingSide.DEBIT, PostingSide.CREDIT));

    /** HR-PAY-REV: ngược HR-PAY. */
    static final DefaultRule HR_PAY_REV = new DefaultRule(
            "HR-PAY-REV",
            "Đảo lương phải trả: Nợ 334 / Có tài khoản chi phí đúng số của bảng lương gốc (thiết kế GĐ 4 mục 7.3)",
            wageLines(PostingSide.CREDIT, PostingSide.DEBIT));

    /** HR-INS: phần doanh nghiệp đóng vào chi phí, phần người lao động trừ ở 334 / Có 338, 3335. */
    static final DefaultRule HR_INS = new DefaultRule(
            "HR-INS",
            "Trích và khấu trừ bảo hiểm, kinh phí công đoàn, thuế TNCN: Nợ tài khoản chi phí phần doanh nghiệp, Nợ 334 phần người "
                    + "lao động / Có 3382, 3383, 3384, 3386, 3335 và tài khoản của khoản khấu trừ khác (thiết kế GĐ 4 mục 7.3)",
            contributionLines(PostingSide.DEBIT, PostingSide.CREDIT));

    /** FIN-SAL: Nợ 334 và các tài khoản phải nộp / Có tài khoản quỹ. */
    static final DefaultRule FIN_SAL = new DefaultRule(
            "FIN-SAL",
            "Chi lương, tạm ứng, nộp bảo hiểm và thuế TNCN: Nợ 334, 3383, 3384, 3386, 3382, 3335 / Có tài khoản quỹ (ADR 0059)",
            List.of(
                    new PostingRuleLineSpec(PostingSide.DEBIT, "334", null, "salaryAmount", null, null, null, null),
                    new PostingRuleLineSpec(PostingSide.DEBIT, "3383", null, "socialInsurance", null, null, null, null),
                    new PostingRuleLineSpec(PostingSide.DEBIT, "3384", null, "healthInsurance", null, null, null, null),
                    new PostingRuleLineSpec(
                            PostingSide.DEBIT, "3386", null, "unemploymentInsurance", null, null, null, null),
                    new PostingRuleLineSpec(PostingSide.DEBIT, "3382", null, "unionFee", null, null, null, null),
                    new PostingRuleLineSpec(PostingSide.DEBIT, "3335", null, "incomeTax", null, null, null, null),
                    new PostingRuleLineSpec(
                            PostingSide.CREDIT, null, "cashAccountCode", "amount", null, null, null, null)));

    /** FIN-SAL-RET: Nợ tài khoản quỹ / Có 334. */
    static final DefaultRule FIN_SAL_RET = new DefaultRule(
            "FIN-SAL-RET",
            "Lương ngân hàng trả lại: Nợ tài khoản quỹ / Có 334 (ADR 0067)",
            List.of(
                    new PostingRuleLineSpec(
                            PostingSide.DEBIT, null, "cashAccountCode", "amount", null, null, null, null),
                    new PostingRuleLineSpec(PostingSide.CREDIT, "334", null, "amount", null, null, null, null)));

    /** HR-INS-REV: ngược HR-INS. */
    static final DefaultRule HR_INS_REV = new DefaultRule(
            "HR-INS-REV",
            "Đảo trích và khấu trừ của bảng lương: đổi bên đúng số của bảng lương gốc (thiết kế GĐ 4 mục 7.3)",
            contributionLines(PostingSide.CREDIT, PostingSide.DEBIT));

    /** Bên {@code cost} mang chi phí, bên {@code payable} mang phải trả. */
    private static List<PostingRuleLineSpec> wageLines(PostingSide cost, PostingSide payable) {
        return List.of(
                payrollLine(cost, "costLines", null),
                payrollLine(cost, "orderCostLines", "line.productionOrderId"),
                payrollLine(payable, "costReductions", null),
                payrollLine(payable, "orderCostReductions", "line.productionOrderId"),
                new PostingRuleLineSpec(payable, "334", null, "total", null, null, null, null));
    }

    private static List<PostingRuleLineSpec> contributionLines(PostingSide cost, PostingSide payable) {
        return List.of(
                payrollLine(cost, "employerCostLines", null),
                new PostingRuleLineSpec(cost, "334", null, "employeeTotal", null, null, null, null),
                new PostingRuleLineSpec(payable, "3382", null, "unionFee", null, null, null, null),
                new PostingRuleLineSpec(payable, "3383", null, "socialInsurance", null, null, null, null),
                new PostingRuleLineSpec(payable, "3384", null, "healthInsurance", null, null, null, null),
                new PostingRuleLineSpec(payable, "3386", null, "unemploymentInsurance", null, null, null, null),
                new PostingRuleLineSpec(payable, "3335", null, "incomeTax", null, null, null, null),
                new PostingRuleLineSpec(
                        payable, null, "line.accountCode", "line.amount", "otherPayableLines", null, null, null));
    }

    private static PostingRuleLineSpec payrollLine(PostingSide side, String list, @Nullable String orderField) {
        return new PostingRuleLineSpec(
                side,
                null,
                "line.accountCode",
                "line.amount",
                list,
                null,
                null,
                "line.orgUnitId",
                null,
                null,
                orderField);
    }

    private static PostingRuleLineSpec overheadLine(PostingSide side) {
        return new PostingRuleLineSpec(
                side, null, "line.expenseAccountCode", "line.amount", "lines", null, null, "line.expenseOrgUnitId");
    }

    private static final List<DefaultRule> DEFAULTS = List.of(
            FIN_RCV,
            FIN_PAY,
            INV_TRF,
            INV_CSG_OUT,
            INV_CSG_IN,
            PUR_GR,
            PUR_GR_REV,
            PUR_INV,
            PUR_REVAL,
            PUR_RET,
            PUR_CN,
            PUR_SVC,
            FA_ACQ,
            SAL_DLV,
            SAL_DLV_REV,
            SAL_INV,
            SAL_OTH,
            SAL_RET,
            SAL_RET_GR,
            SAL_RET_REV,
            INV_OH,
            INV_OH_REV,
            INV_ADJ,
            MFG_ISS,
            MFG_RET,
            MFG_RCV,
            MFG_RCV_REV,
            MFG_SCR,
            MFG_SCR_REV,
            HR_PAY,
            HR_PAY_REV,
            HR_INS,
            HR_INS_REV,
            FIN_SAL,
            FIN_SAL_RET,
            FIN_SUP_REF,
            FIN_CUS_REF,
            FIN_TAX);

    /** Mã sự kiện của các quy tắc mặc định có dòng ở một trong các tài khoản đã cho. */
    static List<String> codesTouching(Collection<String> accounts) {
        return DEFAULTS.stream()
                .filter(rule -> rule.lines().stream().anyMatch(line -> {
                    String account = line.accountCode();
                    return account != null && accounts.contains(account);
                }))
                .map(DefaultRule::eventCode)
                .toList();
    }

    private static List<PostingRuleLineSpec> groupLines(PostingSide side, String orgUnitField) {
        return groupLines(side, "byGroup", orgUnitField);
    }

    /** Một dòng mỗi nhóm hạch toán, số tiền ở {@code <prefix>.<nhóm>}; {@code orgUnitField} trống là đơn vị của chứng từ. */
    private static List<PostingRuleLineSpec> groupLines(
            PostingSide side, String prefix, @Nullable String orgUnitField) {
        return GROUP_ACCOUNTS.stream()
                .map(group -> new PostingRuleLineSpec(
                        side, group.accountCode(), null, prefix + "." + group.field(), null, null, null, orgUnitField))
                .toList();
    }

    private static List<PostingRuleLineSpec> concat(List<PostingRuleLineSpec> first, List<PostingRuleLineSpec> second) {
        return java.util.stream.Stream.concat(first.stream(), second.stream()).toList();
    }

    /** Một quy tắc mặc định: mã sự kiện, diễn giải và các dòng. */
    record DefaultRule(String eventCode, String description, List<PostingRuleLineSpec> lines) {}

    private final PostingRuleRepository rules;

    DefaultPostingRules(PostingRuleRepository rules) {
        this.rules = rules;
    }

    @Override
    public String name() {
        return "accounting-posting-rules";
    }

    @Override
    @Transactional
    public void initializeCurrentTenant() {
        for (DefaultRule rule : DEFAULTS) {
            if (!rules.existsByEventCode(rule.eventCode())) {
                rules.saveAndFlush(new PostingRule(rule.eventCode(), EFFECTIVE_FROM, rule.description(), rule.lines()));
            }
        }
    }
}
