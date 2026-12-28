package vn.mep.platform.internal.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mep.platform.internal.account.AccountRequestService.ImportSummary;
import vn.mep.platform.internal.account.AccountRequestService.LineOutcome;
import vn.mep.platform.internal.iam.AdminGuard;
import vn.mep.platform.internal.iam.AppUserRepository;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.TenantContext;

/** Logic nhập CSV và giới hạn hàng đợi của {@link AccountRequestService}, không DB (repository giả). */
class AccountRequestServiceTest {

    private final AccountRequestRepository requests = mock(AccountRequestRepository.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final JdbcClient jdbc = mock(JdbcClient.class, RETURNS_DEEP_STUBS);
    private final UUID tenant = UUID.randomUUID();

    private AccountRequestService service(int maxOpen) {
        when(requests.saveAllAndFlush(any())).thenAnswer(call -> call.getArgument(0));
        return new AccountRequestService(requests, users, jdbc, maxOpen, mock(AdminGuard.class));
    }

    private <T> T inTenant(java.util.function.Supplier<T> action) {
        return TenantContext.callAs(tenant, UUID.randomUUID(), action);
    }

    private static byte[] csv(String rows) {
        return ("username,email,display_name\n" + rows).getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void importReportsEachLineIndependently() {
        when(requests.existsOpenCreate("da.co")).thenReturn(true);
        AccountRequestService service = service(100);

        ImportSummary summary = inTenant(() -> service.importCsv(csv("""
                hoa.nguyen,hoa@x.vn,Nguyễn Thị Hoa
                da.co,daco@x.vn,Đã có yêu cầu
                ab,ab@x.vn,Tên quá ngắn
                minh,khong-phai-email,Lê Minh
                HOA.NGUYEN,hoa2@x.vn,Trùng trong tệp
                thieu.cot,t@x.vn
                """)));

        assertThat(summary.created()).isEqualTo(1);
        assertThat(summary.rejected()).isEqualTo(5);
        assertThat(summary.lines())
                .extracting(AccountRequestService.LineResult::outcome)
                .containsExactly(
                        LineOutcome.CREATED,
                        LineOutcome.DUPLICATE,
                        LineOutcome.INVALID,
                        LineOutcome.INVALID,
                        LineOutcome.DUPLICATE,
                        LineOutcome.INVALID);
        assertThat(summary.lines().get(0).line()).isEqualTo(2);
        assertThat(summary.lines().get(1).problem()).isNotBlank();
    }

    @Test
    void importStopsCreatingBeyondTheOpenLimitButKeepsReportingEachLine() {
        when(requests.countByStatusIn(any())).thenReturn(1L);
        AccountRequestService service = service(3);

        ImportSummary summary =
                inTenant(() -> service.importCsv(csv("a1a,a1@x.vn,Một\nb2b,b2@x.vn,Hai\nc3c,c3@x.vn,Ba\n")));

        assertThat(summary.created()).isEqualTo(2);
        assertThat(summary.lines())
                .extracting(AccountRequestService.LineResult::outcome)
                .containsExactly(LineOutcome.CREATED, LineOutcome.CREATED, LineOutcome.LIMIT);
    }

    @Test
    void singleRequestIsRefusedWhenTheQueueIsFullOrTheNameIsTaken() {
        when(requests.countByStatusIn(any())).thenReturn(2L);
        assertThatThrownBy(() -> inTenant(() -> service(2).requestCreate("hoa.nguyen", "h@x.vn", "Hoa")))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(AccountRequestErrorCode.ACCOUNT_REQUEST_LIMIT));

        when(requests.countByStatusIn(any())).thenReturn(0L);
        when(requests.existsOpenCreate(eq("hoa.nguyen"))).thenReturn(true);
        assertThatThrownBy(() -> inTenant(() -> service(2).requestCreate(" hoa.nguyen ", "h@x.vn", "Hoa")))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(AccountRequestErrorCode.ACCOUNT_REQUEST_DUPLICATE));
    }

    @Test
    void controlCharactersAreRejectedInNamesAndEmailsEvenInsideQuotedCsvCells() {
        AccountRequestService service = service(100);
        String body =
                "nv.mot,mot@x.vn,\"Nhân viên\nmột\"\nnv.hai,hai@x.vn,Tên\tcó tab\nnv.ba,ba@x.vn,Tên\u202Eđảo\nnv.bon,bon@x.vn,Bình thường\n";

        ImportSummary summary = inTenant(() -> service.importCsv(csv(body)));

        assertThat(summary.lines())
                .extracting(AccountRequestService.LineResult::outcome)
                .containsExactly(LineOutcome.INVALID, LineOutcome.INVALID, LineOutcome.INVALID, LineOutcome.CREATED);
    }

    @Test
    void singleRequestValidatesEveryFieldAtOnce() {
        assertThatThrownBy(() -> inTenant(() -> service(2).requestCreate("a b", "x", " ")))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.violations())
                                .extracting(v -> v.field())
                                .containsExactlyInAnyOrder("username", "email", "displayName"));
    }
}
