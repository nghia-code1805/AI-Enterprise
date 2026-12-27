/**
 * <b>Kế toán</b> – schema PostgreSQL {@code acc}, làm ở GĐ 1.
 * <p>
 * Bộ hạch toán (sự kiện → bút toán theo acc.posting_rule); sổ cái; công nợ phải thu, phải trả theo từng hóa đơn; TSCĐ và khấu hao; chi phí chờ phân bổ; giá thành; thuế; báo cáo tài chính theo TT99; khóa sổ.
 * <p>
 * Chứng từ chính: phiếu kế toán, bảng khấu hao, bảng giá thành.<br>
 * Bảng dữ liệu cốt lõi: {@code account, posting_rule, posting_rule_line, posting_event, journal_entry, journal_line, journal_voucher, journal_voucher_line, open_item, fixed_asset, cost_sheet, fiscal_period}.<br>
 * Đã có (ADR 0029): {@code system_account} (danh mục TT99, toàn cục, chỉ đọc) và {@code account} (tài khoản chi tiết của tenant), gói con {@code internal.account}.<br>
 * Đã có (ADR 0032): sổ cái chỉ thêm {@code journal_entry}/{@code journal_line} và kỳ kế toán {@code fiscal_period} (gói con {@code internal.gl},
 * cửa ghi sổ duy nhất {@code GeneralLedger.post}); phiếu kế toán {@code journal_voucher}/{@code journal_voucher_line} (gói con {@code internal.voucher}).<br>
 * Đã có (ADR 0033): bộ hạch toán theo sự kiện, quy tắc {@code posting_rule}/{@code posting_rule_line} và hàng đợi {@code posting_event}
 * (gói con {@code internal.posting}: mỗi loại sự kiện một bean {@code PostingEventHandler}).<br>
 * Đã có (ADR 0034): công nợ mở {@code open_item} (mỗi dòng sổ cái 131/331 có đối tượng) và lần khớp {@code clearing}/{@code clearing_line}
 * (đích danh, khi đảo, bằng tay; gói con {@code internal.openitem}, ghi qua {@code OpenItemBook}).<br>
 * Đã có (thiết kế GĐ 2 mục 8): đối chiếu tồn kho với sổ cái, gói con {@code internal.reconciliation} (không có bảng).<br>
 * Đã có (ADR 0052, GĐ 3 lát 3a): giá thành theo lệnh, gói con {@code internal.costing}: chứng từ {@code costing_run} với
 * {@code costing_exclusion}, {@code costing_wip_override}, {@code cost_sheet}, {@code costing_run_allocation}, {@code costing_run_variance}
 * và tiêu thức chia {@code cost_allocation_basis}; phần ghi sổ (MFG-CLOSE) làm ở lát 3b.<br>
 * Đã có (ADR 0071): chuyển lợi nhuận đầu năm {@code profit_transfer}/{@code profit_transfer_line} (gói con {@code internal.profit}) và số thuế còn
 * phải nộp cho phiếu chi (gói con {@code internal.tax}, cài cổng {@code TaxBalances} của {@code finance}); chứng từ thuế thu nhập
 * doanh nghiệp {@code income_tax_run}/{@code income_tax_run_item} (cùng gói con), đọc số đã nộp qua {@code FinanceApi}.
 * <p>
 * Chỉ được phụ thuộc: {@code platform}, {@code platform :: kernel}, {@code masterdata}, {@code sales} (chỉ để cài cổng
 * {@code ReceivableExposure}, ADR 0047), {@code inventory} (chỉ để đọc: giá trị tồn cho đối chiếu tồn – sổ cái, thiết kế GĐ 2 D-18,
 * và dòng chảy hàng cho giá thành), {@code manufacturing} (chỉ để đọc: lệnh sản xuất trên dòng bút toán, hoạt động của lệnh cho giá thành,
 * thiết kế GĐ 3 mục 1), {@code hr} (chỉ để đọc: bảng lương chưa duyệt chặn giá thành và khóa kỳ, thiết kế GĐ 4 mục 7.4), {@code purchasing} (chỉ để cài cổng
 * {@code SupplierInvoiceReversalCheck}, ADR 0068), {@code sales :: events}, {@code purchasing :: events}, {@code inventory :: events}, {@code manufacturing :: events}, {@code hr :: events}, {@code finance :: events}.
 * <p>
 * Đặc tả: docs/spec/05-phan-he.md và docs/spec/09-kien-truc.md.
 */
@ApplicationModule(
        displayName = "Kế toán",
        allowedDependencies = {
            "platform",
            "platform :: kernel",
            "masterdata",
            "sales",
            "sales :: events",
            "purchasing",
            "purchasing :: events",
            "inventory",
            "inventory :: events",
            "manufacturing",
            "manufacturing :: events",
            "hr",
            "hr :: events",
            "finance",
            "finance :: events"
        })
@NullMarked
package vn.mep.accounting;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
