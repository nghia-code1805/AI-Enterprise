package vn.mep.contracts.integration;

/**
 * Lõi đã ghi xong một {@link TimePunchBatch}.
 *
 * @param accepted   số lượt mới
 * @param duplicates số lượt đã có từ trước
 * @param rejected   số lượt không nhận: mã thẻ sai dạng, giờ ở tương lai hoặc quá cũ; gửi lại cũng không nhận
 */
public record TimePunchReceipt(int accepted, int duplicates, int rejected) {}
