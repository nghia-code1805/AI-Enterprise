package vn.mep.platform.kernel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class TenantContextTest {

    private static final UUID TENANT_A = UUID.fromString("0193a000-0000-7000-8000-00000000000a");
    private static final UUID TENANT_B = UUID.fromString("0193a000-0000-7000-8000-00000000000b");
    private static final UUID USER_A = UUID.fromString("0193a000-0000-7000-8000-0000000000a1");
    private static final UUID USER_B = UUID.fromString("0193a000-0000-7000-8000-0000000000b1");

    @Test
    void noTenantOutsideScope() {
        assertThat(TenantContext.currentTenantId()).isEmpty();
        assertThat(TenantContext.currentUserId()).isEmpty();
    }

    @Test
    void callAsExposesTenantAndUserAndReturnsValue() {
        String result = TenantContext.callAs(TENANT_A, USER_A, () -> {
            assertThat(TenantContext.currentTenantId()).contains(TENANT_A);
            assertThat(TenantContext.currentUserId()).contains(USER_A);
            assertThat(TenantContext.requireTenantId()).isEqualTo(TENANT_A);
            return "xong";
        });

        assertThat(result).isEqualTo("xong");
        assertThat(TenantContext.currentTenantId()).isEmpty();
        assertThat(TenantContext.currentUserId()).isEmpty();
    }

    @Test
    void callAsAllowsActionToReturnNull() {
        Object result = TenantContext.callAs(TENANT_A, USER_A, () -> null);

        assertThat(result).isNull();
    }

    @Test
    void runAsExposesTenantAndUser() {
        AtomicReference<UUID> tenant = new AtomicReference<>();
        AtomicReference<UUID> user = new AtomicReference<>();

        TenantContext.runAs(TENANT_B, USER_B, () -> {
            tenant.set(TenantContext.requireTenantId());
            user.set(TenantContext.currentUserId().orElseThrow());
        });

        assertThat(tenant).hasValue(TENANT_B);
        assertThat(user).hasValue(USER_B);
        assertThat(TenantContext.currentTenantId()).isEmpty();
    }

    @Test
    void nestedScopeRestoresOuterScope() {
        TenantContext.runAs(TENANT_A, USER_A, () -> {
            TenantContext.runAs(TENANT_B, USER_B, () -> {
                assertThat(TenantContext.currentTenantId()).contains(TENANT_B);
                assertThat(TenantContext.currentUserId()).contains(USER_B);
            });

            assertThat(TenantContext.currentTenantId()).contains(TENANT_A);
            assertThat(TenantContext.currentUserId()).contains(USER_A);
        });

        assertThat(TenantContext.currentTenantId()).isEmpty();
    }

    @Test
    void scopeIsClearedEvenWhenActionThrows() {
        assertThatThrownBy(() -> TenantContext.runAs(TENANT_A, USER_A, () -> {
                    throw new IllegalArgumentException("lỗi trong phạm vi");
                }))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(TenantContext.currentTenantId()).isEmpty();
        assertThat(TenantContext.currentUserId()).isEmpty();
    }

    @Test
    void scopeIsRestoredToOuterValueWhenNestedActionThrows() {
        TenantContext.runAs(TENANT_A, USER_A, () -> {
            assertThatCode(() -> TenantContext.runAs(TENANT_B, USER_B, () -> {
                        throw new IllegalStateException("lỗi lồng nhau");
                    }))
                    .isInstanceOf(IllegalStateException.class);

            assertThat(TenantContext.currentTenantId()).contains(TENANT_A);
        });
    }

    @Test
    void requireTenantIdFailsWithVietnameseMessage() {
        assertThatIllegalStateException()
                .isThrownBy(TenantContext::requireTenantId)
                .withMessageContaining("tenant")
                .withMessageContaining("Không");
    }

    @Test
    void systemUserIdIsTheNilUuid() {
        assertThat(TenantContext.SYSTEM_USER_ID).isEqualTo(new UUID(0L, 0L));
    }

    @Test
    void nullArgumentsAreRejected() {
        assertThatNullPointerException().isThrownBy(() -> TenantContext.callAs(null, USER_A, () -> "x"));
        assertThatNullPointerException().isThrownBy(() -> TenantContext.callAs(TENANT_A, null, () -> "x"));
        assertThatNullPointerException().isThrownBy(() -> TenantContext.callAs(TENANT_A, USER_A, null));
        assertThatNullPointerException().isThrownBy(() -> TenantContext.runAs(null, USER_A, () -> {}));
        assertThatNullPointerException().isThrownBy(() -> TenantContext.runAs(TENANT_A, null, () -> {}));
        assertThatNullPointerException().isThrownBy(() -> TenantContext.runAs(TENANT_A, USER_A, null));
    }

    @Test
    void callWithoutTenantRemovesTheOuterScopeAndRestoresIt() {
        TenantContext.runAs(TENANT_A, USER_A, () -> {
            String result = TenantContext.callWithoutTenant(() -> {
                assertThat(TenantContext.currentTenantId()).isEmpty();
                assertThat(TenantContext.currentUserId()).isEmpty();
                return "xong";
            });

            assertThat(result).isEqualTo("xong");
            assertThat(TenantContext.currentTenantId()).contains(TENANT_A);
            assertThat(TenantContext.currentUserId()).contains(USER_A);
        });
    }

    @Test
    void callWithoutTenantRestoresTheOuterScopeWhenActionThrows() {
        TenantContext.runAs(TENANT_A, USER_A, () -> {
            assertThatThrownBy(() -> TenantContext.callWithoutTenant(() -> {
                        throw new IllegalArgumentException("hỏng");
                    }))
                    .isInstanceOf(IllegalArgumentException.class);

            assertThat(TenantContext.currentTenantId()).contains(TENANT_A);
        });
    }

    @Test
    void callWithoutTenantOutsideAnyScopeLeavesNoScopeBehind() {
        TenantContext.callWithoutTenant(() -> {
            assertThat(TenantContext.currentTenantId()).isEmpty();
            return null;
        });

        assertThat(TenantContext.currentTenantId()).isEmpty();
        assertThatNullPointerException().isThrownBy(() -> TenantContext.callWithoutTenant(null));
    }

    @Test
    void anInnerScopeOpenedInsideCallWithoutTenantIsUndoneToo() {
        TenantContext.runAs(
                TENANT_A,
                USER_A,
                () -> TenantContext.callWithoutTenant(() -> {
                    TenantContext.runAs(
                            TENANT_B,
                            USER_B,
                            () -> assertThat(TenantContext.currentTenantId()).contains(TENANT_B));
                    assertThat(TenantContext.currentTenantId()).isEmpty();
                    return null;
                }));

        assertThat(TenantContext.currentTenantId()).isEmpty();
    }
}
