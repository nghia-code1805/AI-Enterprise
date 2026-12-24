package vn.mep.platform.kernel;

import java.time.LocalDate;

/**
 * Chốt ngày đối với kho và xưởng (ADR 0052, thiết kế GĐ 3 mục 9.7): tháng đã chốt giá thành thì không ghi sổ thêm phiếu kho, biên bản
 * kiểm kê, phiếu báo công đoạn hay đóng lệnh có ngày trong tháng đó hoặc trước đó. {@code accounting} biết tháng nào đã chốt nhưng
 * {@code inventory} và {@code manufacturing} không được phụ thuộc nó, nên interface đặt ở đây và {@code accounting} cài.
 */
public interface StockDateGuard {

    /**
     * Gọi trong transaction ghi sổ, <b>trước</b> khi khóa dòng tồn kho: giữ khóa chia sẻ tới hết transaction để việc chốt giá thành
     * không chen giữa lúc kiểm và lúc commit.
     *
     * @throws BusinessException {@code MEP-ACC-COSTING-CLOSED} khi ngày {@code date} đã bị chốt
     */
    void requireOpen(LocalDate date);
}
