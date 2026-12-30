package vn.mep.accounting.internal.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import vn.mep.accounting.internal.account.PostableAccountService.PostableAccount;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/** Tìm tài khoản hạch toán được (giao diện C2, LO-31): gộp danh mục TT99 và tài khoản chi tiết, bỏ tài khoản tổng hợp. */
@MepIntegrationTest
@AutoConfigureMockMvc
class PostableAccountIT {

    @Autowired
    PostableAccountService postable;

    @Autowired
    AccountService accounts;

    @Autowired
    MockMvc mvc;

    @Test
    void detailAccountsReplaceTheCatalogLeafTheyWereOpenedUnder() {
        UUID tenant = TenantFixtures.newTenant();
        assertThat(codes(tenant, null, "6272", "6273")).containsExactly("6272", "6273");

        Account detail = AsTenantUser.call(
                tenant,
                () -> accounts.create("6272A", "Chi phí vật liệu phân xưởng cắt", "6272", null, null),
                "accounting.account:create");
        assertThat(codes(tenant, null, "6272", "6273")).containsExactly("6272A", "6273");
        assertThat(codes(tenant, "phan xuong cat"))
                .as("tìm theo tên, không dấu")
                .contains("6272A");
        assertThat(codes(tenant, "627", "627")).as("627 là tài khoản tổng hợp").doesNotContain("627");
        assertThat(codes(TenantFixtures.newTenant(), null, "6272"))
                .as("doanh nghiệp khác không thấy tài khoản chi tiết này")
                .containsExactly("6272");

        AsTenantUser.run(
                tenant,
                () -> accounts.create("6272A1", "Chi phí vật liệu máy cắt số một", "6272", detail.requireId(), null),
                "accounting.account:create");
        assertThat(codes(tenant, null, "6272"))
                .as("đã có con thì thành tổng hợp")
                .containsExactly("6272A1");
    }

    @Test
    void codesThatStartWithTheTextComeFirstAndLongAnswersAreCut() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        List<String> found = codes(tenant, "111");
        assertThat(found).isNotEmpty();
        assertThat(found.get(0)).startsWith("111");

        var reader = authentication(TestPrincipals.user(tenant, UUID.randomUUID(), "accounting.account:read"));
        mvc.perform(get("/api/postable-accounts").with(reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(PostableAccountService.MAX_RESULTS))
                .andExpect(jsonPath("$.more").value(true));
        mvc.perform(get("/api/postable-accounts?prefixes=6272,242").with(reader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].code").value("242"))
                .andExpect(jsonPath("$.items[0].detail").value(false))
                .andExpect(jsonPath("$.items[1].code").value("6272"))
                .andExpect(jsonPath("$.more").value(false));
        mvc.perform(get("/api/postable-accounts?prefixes=62_").with(reader)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/postable-accounts")
                        .with(authentication(TestPrincipals.user(tenant, UUID.randomUUID(), "masterdata.uom:read"))))
                .andExpect(status().isForbidden());
    }

    private List<String> codes(UUID tenant, @Nullable String q, String... prefixes) {
        return AsTenantUser.call(tenant, () -> postable.search(q, List.of(prefixes), null), "accounting.account:read")
                .items()
                .stream()
                .map(PostableAccount::code)
                .toList();
    }
}
