package vn.mep.hr.internal.timeclock;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.contracts.integration.TimePunchBatch;
import vn.mep.contracts.integration.TimePunchReceipt;

/** Đường gateway chuyển lượt quẹt của máy về lõi ({@code POST /api/integration/time-punches}); quyền kiểm ở {@link DevicePunchService}. */
@RestController
@Profile("api")
@RequestMapping("/api/integration/time-punches")
public class DevicePunchController {

    private final DevicePunchService service;

    DevicePunchController(DevicePunchService service) {
        this.service = service;
    }

    @PostMapping
    public TimePunchReceipt accept(@RequestBody TimePunchBatch batch) {
        return service.accept(batch);
    }
}
