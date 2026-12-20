package vn.mep.masterdata.internal.currency;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.PageQuery;
import vn.mep.platform.kernel.PageResult;
import vn.mep.platform.kernel.SortableBy;

/** Tỷ giá ({@code /api/exchange-rates}, ADR 0041). Chỉ thêm và đọc; quyền kiểm ở {@link ExchangeRateService}. */
@RestController
@Profile("api")
@RequestMapping("/api/exchange-rates")
public class ExchangeRateController {

    private final ExchangeRateService service;

    ExchangeRateController(ExchangeRateService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<ExchangeRateView> list(
            @RequestParam(required = false) @Nullable UUID currencyId,
            @SortableBy(
                            value = {"rateDate", "createdAt"},
                            defaultSort = "rateDate,desc")
                    PageQuery pageQuery) {
        return PageResult.of(service.page(currencyId, pageQuery.toPageable())).map(ExchangeRateController::view);
    }

    /** Tỷ giá hiệu lực của ngoại tệ {@code currency} (mã ISO 4217) ở ngày {@code date}. */
    @GetMapping("/effective")
    public ExchangeRateEffectiveView effective(
            @RequestParam String currency,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        ExchangeRateService.Effective found = service.lookup(currency, date);
        ExchangeRate rate = found.rate();
        return new ExchangeRateEffectiveView(
                found.currency().getCode(), rate.getRateDate(), rate.getBuyRate(), rate.getSellRate());
    }

    @GetMapping("/{id}")
    public ResponseEntity<ExchangeRateView> get(@PathVariable UUID id) {
        ExchangeRate rate = service.get(id);
        return ResponseEntity.ok().eTag(ETags.of(rate)).body(view(rate));
    }

    @PostMapping
    public ResponseEntity<ExchangeRateView> create(@Valid @RequestBody ExchangeRateCreateRequest request) {
        ExchangeRate rate =
                service.create(request.currencyId(), request.rateDate(), request.buyRate(), request.sellRate());
        return ResponseEntity.created(URI.create("/api/exchange-rates/" + rate.requireId()))
                .eTag(ETags.of(rate))
                .body(view(rate));
    }

    private static ExchangeRateView view(ExchangeRate rate) {
        return new ExchangeRateView(
                rate.requireId(),
                rate.getCurrencyId(),
                rate.getRateDate(),
                rate.getBuyRate(),
                rate.getSellRate(),
                rate.getCreatedAt(),
                rate.getCreatedBy());
    }

    public record ExchangeRateCreateRequest(
            @NotNull UUID currencyId,
            @NotNull LocalDate rateDate,
            @NotNull @Digits(integer = 15, fraction = 10) BigDecimal buyRate,
            @NotNull @Digits(integer = 15, fraction = 10) BigDecimal sellRate) {}

    public record ExchangeRateView(
            UUID id,
            UUID currencyId,
            LocalDate rateDate,
            BigDecimal buyRate,
            BigDecimal sellRate,
            @Nullable Instant createdAt,
            @Nullable UUID createdBy) {}

    public record ExchangeRateEffectiveView(
            String currency, LocalDate rateDate, BigDecimal buyRate, BigDecimal sellRate) {}
}
