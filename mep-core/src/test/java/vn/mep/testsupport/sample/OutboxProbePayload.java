package vn.mep.testsupport.sample;

import java.math.BigDecimal;
import java.util.UUID;

/** Nội dung sự kiện của các handler outbox mẫu; số tiền kiểm đường đi {@code BigDecimal} qua JSON. */
public record OutboxProbePayload(UUID voucherId, BigDecimal amount) {}
