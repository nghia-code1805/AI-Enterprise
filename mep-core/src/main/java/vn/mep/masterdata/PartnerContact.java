package vn.mep.masterdata;

import org.jspecify.annotations.Nullable;

/** Tên, mã số thuế và địa chỉ hiện nay của một đối tác, để in lên chứng từ gửi cho họ (ADR 0075). */
public record PartnerContact(
        String name, @Nullable String taxCode, @Nullable String address) {}
