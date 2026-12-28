package vn.mep.platform.internal.document;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.springframework.stereotype.Component;
import vn.mep.platform.internal.document.DocumentTypeCatalog.DocumentType;

/**
 * Mọi loại luồng duyệt lập được (ADR 0022): mỗi loại chứng từ một loại, cộng các loại ngoại lệ mà lớp chứng từ khai ở
 * {@code DocumentEntity.exceptionFlowTypes()}.
 */
@Component
public class ApprovalFlowTypes {

    /**
     * Một loại luồng.
     *
     * @param type mã loại, lưu ở {@code plt.approval_flow.doc_type}
     * @param documentType loại chứng từ đi luồng này
     * @param approvePermission quyền phải có để duyệt loại chứng từ đó
     * @param hasAmount chứng từ có giá trị để chia ngưỡng
     * @param required không có luồng khớp thì chứng từ không trình được, thay vì rơi về một cấp duyệt
     */
    public record ApprovalFlowType(
            String type, String documentType, String approvePermission, boolean hasAmount, boolean required) {}

    private final Map<String, ApprovalFlowType> types;

    ApprovalFlowTypes(DocumentTypeCatalog catalog) {
        Map<String, ApprovalFlowType> found = new TreeMap<>();
        for (DocumentType document : catalog.all()) {
            for (ApprovalFlowType type : of(document)) {
                if (found.put(type.type(), type) != null) {
                    throw new IllegalStateException("Hai lớp chứng từ cùng loại luồng " + type.type());
                }
            }
        }
        this.types = Collections.unmodifiableMap(found);
    }

    public Collection<ApprovalFlowType> all() {
        return types.values();
    }

    public Optional<ApprovalFlowType> find(String type) {
        return Optional.ofNullable(types.get(type));
    }

    private static Collection<ApprovalFlowType> of(DocumentType document) {
        Collection<ApprovalFlowType> result = new ArrayList<>();
        result.add(new ApprovalFlowType(
                document.type(),
                document.type(),
                document.approvePermission(),
                document.hasApprovalAmount(),
                document.requiresConfiguredFlow()));
        for (String exception : document.exceptionFlowTypes()) {
            result.add(new ApprovalFlowType(
                    exception, document.type(), document.approvePermission(), document.hasApprovalAmount(), true));
        }
        return result;
    }
}
