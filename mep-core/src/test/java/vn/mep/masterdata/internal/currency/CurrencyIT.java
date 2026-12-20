package vn.mep.masterdata.internal.currency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.ObjectMapper;
import vn.mep.masterdata.ExchangeRateInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.internal.MasterDataErrorCode;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ErrorCode;
import vn.mep.testsupport.AsTenantUser;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Ngoại tệ và tỷ giá (ADR 0041): mã duy nhất và không phải VND, tỷ giá chỉ thêm (database chặn sửa, xóa), tra theo ngày, dòng ghi
 * sau cùng ngày thay dòng trước, cách ly tenant, quyền, {@code MasterDataApi} cho module khác và hợp đồng HTTP.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
class CurrencyIT {

    private static final String[] ALL = {
        "masterdata.currency:read",
        "masterdata.currency:create",
        "masterdata.currency:update",
        "masterdata.exchange-rate:read",
        "masterdata.exchange-rate:create"
    };

    private static final LocalDate DEC_1 = LocalDate.of(2026, 12, 1);
    private static final LocalDate DEC_10 = LocalDate.of(2026, 12, 10);

    @Autowired
    CurrencyService currencies;

    @Autowired
    ExchangeRateService rates;

    @Autowired
    MasterDataApi api;

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Test
    void codeIsUniquePerTenantAndFreeInAnotherTenant() {
        UUID a = TenantFixtures.newTenant();
        UUID b = TenantFixtures.newTenant();
        AsTenantUser.call(a, () -> currencies.create("USD", "Đô la Mỹ", 2), ALL);

        assertCode(
                () -> AsTenantUser.call(a, () -> currencies.create("USD", "Trùng", 2), ALL),
                MasterDataErrorCode.CODE_TAKEN);
        assertThat(AsTenantUser.call(b, () -> currencies.create("USD", "Đô la Mỹ", 2), ALL)
                        .getCode())
                .isEqualTo("USD");
    }

    @Test
    void ratesAreLookedUpByDateAndTheLatestEntryOfTheSameDateWins() {
        UUID tenant = TenantFixtures.newTenant();
        UUID usd = AsTenantUser.call(tenant, () -> currencies.create("USD", "Đô la Mỹ", 2), ALL)
                .requireId();
        AsTenantUser.call(tenant, () -> rates.create(usd, DEC_1, rate("24000"), rate("24100")), ALL);
        AsTenantUser.call(tenant, () -> rates.create(usd, DEC_10, rate("25000.5"), rate("25100")), ALL);

        ExchangeRateInfo onDec5 =
                AsTenantUser.call(tenant, () -> api.exchangeRate("USD", LocalDate.of(2026, 12, 5)), ALL);
        assertThat(onDec5.rateDate()).isEqualTo(DEC_1);
        assertThat(onDec5.buyRate()).isEqualByComparingTo("24000");
        assertThat(onDec5.buyRate().scale()).isEqualTo(4);
        assertThat(AsTenantUser.call(tenant, () -> api.exchangeRate("USD", DEC_10), ALL)
                        .buyRate())
                .isEqualByComparingTo("25000.5");
        assertCode(
                () -> AsTenantUser.call(tenant, () -> api.exchangeRate("USD", LocalDate.of(2026, 11, 30)), ALL),
                MasterDataErrorCode.EXCHANGE_RATE_NOT_FOUND);

        // nhập sai thì thêm dòng mới cùng ngày: dòng ghi sau cùng thay dòng trước, dòng cũ vẫn còn
        AsTenantUser.call(tenant, () -> rates.create(usd, DEC_10, rate("25010"), rate("25110")), ALL);
        assertThat(AsTenantUser.call(tenant, () -> rates.lookup("USD", DEC_10), ALL)
                        .rate()
                        .getBuyRate())
                .isEqualByComparingTo("25010");
        assertThat(AsTenantUser.call(tenant, () -> api.exchangeRate("USD", DEC_10), ALL)
                        .sellRate())
                .isEqualByComparingTo("25110");
        assertThat(AsTenantUser.call(
                        tenant,
                        () -> rates.page(usd, org.springframework.data.domain.PageRequest.of(0, 10))
                                .getTotalElements(),
                        ALL))
                .isEqualTo(3L);
    }

    @Test
    void invalidRatesAreRejectedWithFieldViolations() {
        UUID tenant = TenantFixtures.newTenant();
        UUID usd = AsTenantUser.call(tenant, () -> currencies.create("USD", "Đô la Mỹ", 2), ALL)
                .requireId();

        assertCode(
                () -> AsTenantUser.call(tenant, () -> rates.create(usd, DEC_1, rate("25100"), rate("25000")), ALL),
                MasterDataErrorCode.EXCHANGE_RATE_INVALID);
        assertCode(
                () -> AsTenantUser.call(tenant, () -> rates.create(usd, DEC_1, rate("0"), rate("1")), ALL),
                MasterDataErrorCode.EXCHANGE_RATE_INVALID);
        assertCode(
                () -> AsTenantUser.call(
                        tenant, () -> rates.create(usd, DEC_1, rate("24000.12345"), rate("25000")), ALL),
                MasterDataErrorCode.EXCHANGE_RATE_INVALID);
        // đuôi số 0 thừa không phải số lẻ thật
        assertThat(AsTenantUser.call(tenant, () -> rates.create(usd, DEC_1, rate("24000.12340"), rate("25000")), ALL)
                        .getBuyRate())
                .isEqualByComparingTo("24000.1234");
    }

    @Test
    void inactiveCurrencyIsNotUsableButItsRatesStillResolve() {
        UUID tenant = TenantFixtures.newTenant();
        Currency eur = AsTenantUser.call(tenant, () -> currencies.create("EUR", "Euro", 2), ALL);
        AsTenantUser.call(tenant, () -> rates.create(eur.requireId(), DEC_1, rate("27000"), rate("27200")), ALL);
        assertThat(AsTenantUser.call(tenant, () -> api.usableCurrency("EUR"), ALL))
                .hasValueSatisfying(info -> assertThat(info.minorUnits()).isEqualTo(2));

        AsTenantUser.call(
                tenant, () -> currencies.update(eur.requireId(), eur.getVersion(), "Euro", MasterStatus.INACTIVE), ALL);

        assertThat(AsTenantUser.call(tenant, () -> api.usableCurrency("EUR"), ALL))
                .isEmpty();
        assertThat(AsTenantUser.call(tenant, () -> api.usableCurrency("VND"), ALL))
                .isEmpty();
        assertThat(AsTenantUser.call(tenant, () -> api.currency("EUR"), ALL))
                .hasValueSatisfying(info -> assertThat(info.minorUnits()).isEqualTo(2));
        assertThat(AsTenantUser.call(tenant, () -> api.currency("VND"), ALL)).isEmpty();
        assertThat(AsTenantUser.call(tenant, () -> api.exchangeRate("EUR", DEC_10), ALL)
                        .buyRate())
                .isEqualByComparingTo("27000");
        assertCode(
                () -> AsTenantUser.call(tenant, () -> rates.create(eur.requireId(), DEC_10, rate("1"), rate("1")), ALL),
                MasterDataErrorCode.REFERENCE_INACTIVE);
    }

    @Test
    void ratesAreAppendOnlyAtTheDatabaseAndIsolatedByTenant() {
        UUID a = TenantFixtures.newTenant();
        UUID b = TenantFixtures.newTenant();
        UUID usd = AsTenantUser.call(a, () -> currencies.create("USD", "Đô la Mỹ", 2), ALL)
                .requireId();
        AsTenantUser.call(a, () -> rates.create(usd, DEC_1, rate("24000"), rate("24100")), ALL);

        assertThat(AsTenantUser.sqlState(MepPostgres.APP, a, "update md.exchange_rate set buy_rate = 1"))
                .as("mep_app không có quyền sửa")
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState(MepPostgres.APP, a, "delete from md.exchange_rate"))
                .isEqualTo("42501");
        assertThat(AsTenantUser.sqlState(MepPostgres.OWNER, a, "update md.exchange_rate set buy_rate = 1"))
                .as("chủ bảng cũng bị trigger chặn")
                .isEqualTo("MEP03");
        assertThat(AsTenantUser.sqlState(MepPostgres.OWNER, a, "truncate md.exchange_rate"))
                .as("truncate cả bảng cũng bị chặn")
                .isEqualTo("MEP03");
        assertCode(() -> AsTenantUser.call(b, () -> rates.lookup("USD", DEC_10), ALL), CommonErrorCode.NOT_FOUND);
        assertCode(
                () -> AsTenantUser.call(b, () -> rates.create(usd, DEC_1, rate("1"), rate("1")), ALL),
                MasterDataErrorCode.REFERENCE_INACTIVE);
        assertThat(AsTenantUser.call(b, () -> api.usableCurrency("USD"), ALL)).isEmpty();
    }

    @Test
    void permissionsAreCheckedAtTheService() {
        UUID tenant = TenantFixtures.newTenant();

        assertThatThrownBy(() ->
                        AsTenantUser.call(tenant, () -> currencies.create("USD", "X", 2), "masterdata.currency:read"))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> AsTenantUser.call(
                        tenant,
                        () -> rates.create(UUID.randomUUID(), DEC_1, rate("1"), rate("1")),
                        "masterdata.currency:create"))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> AsTenantUser.call(tenant, () -> rates.lookup("USD", DEC_1)))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void httpContractCoversCreateEditLookupAndErrors() throws Exception {
        UUID tenant = TenantFixtures.newTenant();
        var user = authentication(TestPrincipals.newUser(tenant, ALL));

        MvcResult created = mvc.perform(
                        postJson("/api/currencies", "{\"code\":\"JPY\",\"name\":\" Yên Nhật \",\"minorUnits\":0}")
                                .with(user))
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.name").value("Yên Nhật"))
                .andExpect(jsonPath("$.minorUnits").value(0))
                .andReturn();
        String id = json.readTree(created.getResponse().getContentAsString())
                .get("id")
                .asString();

        mvc.perform(postJson("/api/currencies", "{\"code\":\"VND\",\"name\":\"Đồng\",\"minorUnits\":0}")
                        .with(user))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEP-API-VALIDATION"));
        mvc.perform(postJson("/api/currencies", "{\"code\":\"jpy\",\"name\":\"x\",\"minorUnits\":0}")
                        .with(user))
                .andExpect(status().isBadRequest());
        mvc.perform(postJson("/api/currencies", "{\"code\":\"JPY\",\"name\":\"Trùng\",\"minorUnits\":0}")
                        .with(user))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEP-MD-CODE-TAKEN"));
        mvc.perform(put("/api/currencies/" + id)
                        .with(user)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Yên\",\"status\":\"ACTIVE\"}"))
                .andExpect(status().isPreconditionRequired());
        mvc.perform(put("/api/currencies/" + id)
                        .with(user)
                        .header("If-Match", "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Yên\",\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""));

        mvc.perform(postJson(
                                "/api/exchange-rates",
                                "{\"currencyId\":\"" + id
                                        + "\",\"rateDate\":\"2026-12-01\",\"buyRate\":\"165.1234\",\"sellRate\":\"166\"}")
                        .with(user))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.buyRate").value("165.1234"))
                .andExpect(jsonPath("$.sellRate").value("166.0000"));
        mvc.perform(postJson(
                                "/api/exchange-rates",
                                "{\"currencyId\":\"" + id
                                        + "\",\"rateDate\":\"2026-12-01\",\"buyRate\":\"1.123456\",\"sellRate\":\"2\"}")
                        .with(user))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-MD-EXCHANGE-RATE-INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("buyRate"));
        mvc.perform(postJson(
                                "/api/exchange-rates",
                                "{\"currencyId\":\"" + id
                                        + "\",\"rateDate\":\"2026-12-01\",\"buyRate\":\"5\",\"sellRate\":\"4\"}")
                        .with(user))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-MD-EXCHANGE-RATE-INVALID"));

        mvc.perform(get("/api/exchange-rates/effective?currency=JPY&date=2026-12-31")
                        .with(user))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currency").value("JPY"))
                .andExpect(jsonPath("$.rateDate").value("2026-12-01"))
                .andExpect(jsonPath("$.buyRate").value("165.1234"));
        mvc.perform(get("/api/exchange-rates/effective?currency=JPY&date=2026-11-30")
                        .with(user))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MEP-MD-EXCHANGE-RATE-NOT-FOUND"));
        mvc.perform(get("/api/exchange-rates?currencyId=" + id).with(user))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1));
    }

    private static BigDecimal rate(String value) {
        return new BigDecimal(value);
    }

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(expected));
    }
}
