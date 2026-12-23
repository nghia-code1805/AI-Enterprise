package vn.mep.integration.einvoice;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Cấu hình hóa đơn điện tử của gateway ({@code mep.einvoice.*}).
 *
 * @param provider  nhà cung cấp dùng ở bản gateway này; hiện chỉ có {@code simulated} (chỉ profile {@code dev})
 * @param simulated cấu hình bản giả lập
 */
@ConfigurationProperties("mep.einvoice")
public record EInvoiceProperties(
        @Nullable String provider, @DefaultValue Simulated simulated) {

    /**
     * @param mode         cách bản giả lập trả lời, để thử luồng lỗi
     * @param seriesSuffix ba chữ cuối của ký hiệu hóa đơn
     */
    public record Simulated(
            @DefaultValue("OK") Mode mode,
            @DefaultValue("TAA") String seriesSuffix) {}

    /** Cách bản giả lập trả lời. */
    public enum Mode {
        /** Phát hành được. */
        OK,
        /** Tạm thời không dùng được: hóa đơn ở lại "chờ phát hành". */
        UNAVAILABLE,
        /** Từ chối dứt khoát. */
        REJECT
    }
}
