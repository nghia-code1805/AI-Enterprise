package vn.mep.testsupport.sample;

import java.util.UUID;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Endpoint thăm dò cho test lỗi của change feed ở <b>commit</b>: {@code POST} chạy trong transaction bao request của bộ lọc
 * {@code Idempotency-Key} (commit nằm ở bộ lọc), {@code PUT} chạy qua service {@code @Transactional} thường (commit nằm ở
 * service, lỗi đi qua advice của MVC). Cả hai gọi {@link ChangeFeedProbeService#touch}. Nạp bằng {@code @Import}.
 */
@TestComponent
@RestController
@Profile("api")
@RequestMapping(ChangeFeedProbeController.BASE_PATH)
public class ChangeFeedProbeController {

    public static final String BASE_PATH = "/api/test/change-feed";

    private final ChangeFeedProbeService service;

    ChangeFeedProbeController(ChangeFeedProbeService service) {
        this.service = service;
    }

    @PostMapping
    public void create(@RequestParam("id") UUID id) {
        service.touch(id);
    }

    @PutMapping
    public void update(@RequestParam("id") UUID id) {
        service.touch(id);
    }
}
