package vn.mep.testsupport.web;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Endpoint thăm dò cho test tài liệu OpenAPI (ADR 0014): trả một record có đủ bốn kiểu mà quy ước JSON của lõi đặc
 * biệt chú ý (tiền là chuỗi, kể cả tiền có thể vắng ({@code discount}, {@code @Nullable}), thời điểm và ngày theo ISO-8601, số đếm vẫn là số nguyên) để test khẳng định schema trong
 * {@code /v3/api-docs} nói đúng điều mà JSON trên dây thật sự chứa. Nạp bằng {@code @Import}; không bao giờ lọt vào
 * {@code docs/api/openapi.json} vì {@code @TestComponent} không được quét.
 */
@TestComponent
@RestController
@Profile("api")
@RequestMapping("/api/test/money-probe")
public class MoneyProbeController {

    /** Một số liệu mẫu cho mỗi kiểu cần quan tâm. */
    public record MoneyProbe(
            BigDecimal amount,
            Instant at,
            LocalDate day,
            long count,
            @Nullable BigDecimal discount) {}

    @GetMapping
    public MoneyProbe probe() {
        return new MoneyProbe(
                new BigDecimal("1000.50"), Instant.parse("2026-11-23T03:04:05Z"), LocalDate.of(2026, 11, 23), 7L, null);
    }
}
