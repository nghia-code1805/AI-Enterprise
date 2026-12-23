package vn.mep.masterdata;

import org.jspecify.annotations.Nullable;

/**
 * Khách hàng như hóa đơn bán cần biết.
 *
 * @param name            tên khách hàng
 * @param taxCode         mã số thuế; trống là cá nhân
 * @param address         địa chỉ
 * @param paymentTermDays số ngày được nợ: hạn thu là ngày hóa đơn cộng số ngày này
 */
public record CustomerBillingInfo(
        String name, @Nullable String taxCode, @Nullable String address, int paymentTermDays) {}
