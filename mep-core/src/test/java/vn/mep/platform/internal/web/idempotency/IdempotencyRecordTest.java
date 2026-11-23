package vn.mep.platform.internal.web.idempotency;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Bản ghi phản hồi đã lưu không bị đổi từ bên ngoài qua mảng byte mà nó nhận vào hoặc trả ra. */
class IdempotencyRecordTest {

    @Test
    void responseBodyIsCopiedOnTheWayInAndOut() {
        byte[] original = {1, 2, 3};

        IdempotencyRecord record = new IdempotencyRecord(
                UUID.randomUUID(),
                "key-1",
                "a".repeat(64),
                "POST",
                "/api/probe",
                201,
                null,
                null,
                null,
                original,
                Instant.parse("2026-11-24T00:00:00Z"));
        original[0] = 99;
        byte[] firstRead = record.getResponseBody();
        firstRead[1] = 99;

        assertThat(record.getResponseBody()).containsExactly(1, 2, 3);
    }
}
