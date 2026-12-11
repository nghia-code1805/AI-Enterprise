package vn.mep.accounting.internal.account;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.accounting.internal.account.SystemAccountService.SystemAccount;

/** Danh mục tài khoản TT99 ({@code /api/system-accounts}, ADR 0029): chỉ đọc, dùng chung mọi tenant. */
@RestController
@Profile("api")
@RequestMapping("/api/system-accounts")
public class SystemAccountController {

    private final SystemAccountService service;

    SystemAccountController(SystemAccountService service) {
        this.service = service;
    }

    /** Toàn bộ danh mục theo số hiệu (vài trăm dòng, không phân trang); {@code level=1} chỉ lấy tài khoản cấp 1. */
    @GetMapping
    public List<SystemAccountView> list(@RequestParam(required = false) @Nullable @Min(1) @Max(4) Integer level) {
        return service.list(level).stream().map(SystemAccountController::view).toList();
    }

    private static SystemAccountView view(SystemAccount account) {
        return new SystemAccountView(
                account.code(), account.name(), account.level(), account.parentCode(), account.leaf());
    }

    public record SystemAccountView(
            String code, String name, int level, @Nullable String parentCode, boolean leaf) {}
}
