package vn.mep.finance.internal.transfer;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.ETags;
import vn.mep.platform.kernel.FieldViolation;

/** Mẫu tệp chuyển tiền của một quỹ ngân hàng. Quyền kiểm ở {@link TransferLayoutService}. */
@RestController
@Profile("api")
@RequestMapping("/api/cash-accounts/{cashAccountId}/transfer-layout")
public class TransferLayoutController {

    private final TransferLayoutService service;

    TransferLayoutController(TransferLayoutService service) {
        this.service = service;
    }

    /** Mẫu đang áp dụng; quỹ chưa khai thì là mẫu chung với {@code ETag: "0"}. */
    @GetMapping
    public ResponseEntity<TransferLayoutBody> get(@PathVariable UUID cashAccountId) {
        return response(service.get(cashAccountId));
    }

    /** Khai hoặc thay cả mẫu. */
    @PutMapping
    public ResponseEntity<TransferLayoutBody> update(
            @PathVariable UUID cashAccountId,
            @RequestHeader(name = ETags.IF_MATCH_HEADER, required = false) @Nullable String ifMatch,
            @Valid @RequestBody TransferLayoutBody request) {
        Map<String, String> codes = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (int i = 0; i < request.bankCodes().size(); i++) {
            TransferBankCode bank = request.bankCodes().get(i);
            if (codes.put(bank.bankName().strip(), bank.code().strip()) != null) {
                throw new BusinessException(
                        CommonErrorCode.VALIDATION,
                        "Mẫu tệp chuyển tiền không hợp lệ.",
                        List.of(new FieldViolation(
                                "bankCodes[" + i + "].bankName", "Ngân hàng này đã có mã ở dòng khác.")));
            }
        }
        return response(service.change(
                cashAccountId,
                ETags.parseIfMatch(ifMatch),
                new TransferFormat(
                        request.fileFormat(),
                        request.columns().stream()
                                .map(column ->
                                        new TransferFormat.Column(column.title().strip(), column.field()))
                                .toList(),
                        request.contentMaxLength(),
                        request.maxRows(),
                        codes)));
    }

    private static ResponseEntity<TransferLayoutBody> response(TransferLayoutService.Declared declared) {
        TransferFormat format = declared.format();
        List<TransferBankCode> codes = new ArrayList<>();
        format.bankCodes().forEach((name, code) -> codes.add(new TransferBankCode(name, code)));
        return ResponseEntity.ok()
                .eTag(ETags.of(declared.revision()))
                .body(new TransferLayoutBody(
                        format.fileFormat(),
                        format.columns().stream()
                                .map(column -> new TransferLayoutColumn(column.title(), column.field()))
                                .toList(),
                        format.contentMaxLength(),
                        format.maxRows(),
                        codes));
    }

    /** Mẫu tệp, dùng cho cả gửi lên và trả về. */
    public record TransferLayoutBody(
            @NotNull TransferFormat.FileFormat fileFormat,

            @NotEmpty @Size(max = 20) List<@NotNull @Valid TransferLayoutColumn> columns,

            @Min(20) @Max(500) int contentMaxLength,
            @Min(1) @Max(5000) int maxRows,

            @NotNull @Size(max = 200) List<@NotNull @Valid TransferBankCode> bankCodes) {}

    public record TransferLayoutColumn(
            @NotBlank @Size(max = 200) String title,
            @NotNull TransferField field) {}

    public record TransferBankCode(
            @NotBlank @Size(max = 200) String bankName,
            @NotBlank @Size(max = 50) String code) {}
}
