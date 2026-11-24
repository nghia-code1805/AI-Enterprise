package vn.mep.platform.internal.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;
import vn.mep.platform.OutboxHandler;
import vn.mep.platform.OutboxMessage;

/** Đăng ký handler outbox: tên duy nhất và đúng dạng, loại sự kiện đúng dạng, trả về theo thứ tự tên. */
class OutboxHandlerRegistryTest {

    private static final String EVENT = "tst.SampleVoucherApproved";

    @Test
    void handlersAreReturnedSortedByNameForTheirEventType() {
        OutboxHandler<?> c = handler("ke-toan-c", EVENT);
        OutboxHandler<?> a = handler("ke-toan-a", EVENT);
        OutboxHandler<?> b = handler("ke-toan-b", EVENT);
        OutboxHandler<?> other = handler("kho-hang", "tst.StockMoved");

        OutboxHandlerRegistry registry = new OutboxHandlerRegistry(List.of(c, other, a, b));

        assertThat(registry.handlersFor(EVENT)).containsExactly(a, b, c);
        assertThat(registry.handlersFor("tst.StockMoved")).containsExactly(other);
    }

    @Test
    void unknownEventTypeHasNoHandlers() {
        OutboxHandlerRegistry registry = new OutboxHandlerRegistry(List.of(handler("ke-toan", EVENT)));

        assertThat(registry.handlersFor("tst.NobodyListens")).isEmpty();
        assertThat(new OutboxHandlerRegistry(List.of()).handlersFor(EVENT)).isEmpty();
    }

    @Test
    void duplicateNameIsRejectedEvenForDifferentEventTypes() {
        assertThatThrownBy(() -> new OutboxHandlerRegistry(
                        List.of(handler("ke-toan", EVENT), handler("ke-toan", "tst.StockMoved"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ke-toan");
    }

    @Test
    void malformedNamesAreRejected() {
        for (String name :
                List.of("", "ab", "Ke-toan", "ke_toan", "1ke-toan", "ke toan", "ke-toan\n", "a".repeat(101))) {
            assertThatThrownBy(() -> new OutboxHandlerRegistry(List.of(handler(name, EVENT))))
                    .as("tên %s", name)
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void longestAllowedNameIsAccepted() {
        String name = "a" + "b".repeat(99);

        assertThat(new OutboxHandlerRegistry(List.of(handler(name, EVENT))).handlersFor(EVENT))
                .hasSize(1);
    }

    @Test
    void malformedEventTypesAreRejected() {
        for (String eventType :
                List.of("", "SampleVoucherApproved", "tst.sampleVoucher", "TST.SampleVoucherApproved", "tst.Ab")) {
            assertThatThrownBy(() -> new OutboxHandlerRegistry(List.of(handler("ke-toan", eventType))))
                    .as("loại %s", eventType)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("ke-toan");
        }
    }

    private static OutboxHandler<?> handler(String name, String eventType) {
        return new OutboxHandler<String>() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public String eventType() {
                return eventType;
            }

            @Override
            public Class<String> payloadType() {
                return String.class;
            }

            @Override
            public void handle(OutboxMessage message, String payload) {}
        };
    }
}
