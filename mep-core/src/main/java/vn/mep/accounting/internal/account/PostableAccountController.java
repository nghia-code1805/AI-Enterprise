package vn.mep.accounting.internal.account;

import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Tài khoản hạch toán được ({@code GET /api/postable-accounts}). Quyền kiểm ở {@link PostableAccountService}. */
@RestController
@Profile("api")
public class PostableAccountController {

    private final PostableAccountService service;

    PostableAccountController(PostableAccountService service) {
        this.service = service;
    }

    /** Tối đa 50 tài khoản mỗi lần; {@code prefixes} là các đầu số hiệu, ví dụ {@code 627,641,642}. */
    @GetMapping("/api/postable-accounts")
    public PostableAccountListView search(
            @RequestParam(required = false) @Nullable String q,
            @RequestParam(required = false, defaultValue = "") List<String> prefixes,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Nullable LocalDate on) {
        PostableAccountService.PostableAccounts found = service.search(q, prefixes, on);
        return new PostableAccountListView(
                found.items().stream()
                        .map(account -> new PostableAccountView(account.code(), account.name(), account.detail()))
                        .toList(),
                found.more());
    }

    public record PostableAccountListView(List<PostableAccountView> items, boolean more) {}

    public record PostableAccountView(String code, String name, boolean detail) {}
}
