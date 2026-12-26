package vn.mep.sales.internal.invoice;

import org.jspecify.annotations.Nullable;

/** Người mua trên hóa đơn điện tử đã gửi phát hành, giữ nguyên khi thông tin khách hàng đổi về sau (ADR 0069). */
public record EInvoiceBuyerView(
        String name, @Nullable String taxCode, @Nullable String address) {

    /** Trống khi chứng từ chưa gửi phát hành, hoặc phát hành trước khi có bản chụp. */
    public static @Nullable EInvoiceBuyerView of(
            @Nullable String name, @Nullable String taxCode, @Nullable String address) {
        return name == null ? null : new EInvoiceBuyerView(name, taxCode, address);
    }
}
