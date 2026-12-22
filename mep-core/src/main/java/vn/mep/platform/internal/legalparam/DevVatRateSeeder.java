package vn.mep.platform.internal.legalparam;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import vn.mep.platform.LegalParamValue.Unit;

/**
 * Nạp thuế suất GTGT mẫu ({@code vat.rate.standard|reduced|zero}, GĐ 2, D-19) lúc lõi khởi động ở máy dev, để thử bán và mua
 * hàng mà không phải gọi API của bên vận hành. Môi trường thật không bao giờ chạy lớp này: thuế suất do bên vận hành nạp qua
 * {@code POST /api/operator/legal-params} theo văn bản pháp luật (ADR 0027). Khóa đã có dòng nào thì bỏ qua, nên chạy lại không
 * thêm trùng và không đè số bên vận hành đã nạp. Số ở đây là dữ liệu mẫu của dev, không phải nguồn của thuế suất.
 */
@Component
@Profile("api & dev")
class DevVatRateSeeder implements ApplicationRunner {

    private static final LocalDate FROM = LocalDate.of(2000, 1, 1);
    private static final String SOURCE = "Dữ liệu mẫu của máy dev (Luật Thuế GTGT); không dùng ở môi trường thật";

    private final LegalParamRepository repository;

    DevVatRateSeeder(LegalParamRepository repository) {
        this.repository = repository;
    }

    @Override
    public void run(ApplicationArguments args) {
        seed("vat.rate.standard", "10");
        seed("vat.rate.reduced", "5");
        seed("vat.rate.zero", "0");
    }

    private void seed(String key, String percent) {
        if (repository.unitOf(key).isEmpty()) {
            repository.add(key, null, new BigDecimal(percent), Unit.PERCENT, FROM, null, SOURCE, "dev-seeder");
        }
    }
}
