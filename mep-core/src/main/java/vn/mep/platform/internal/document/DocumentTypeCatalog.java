package vn.mep.platform.internal.document;

import jakarta.persistence.metamodel.EntityType;
import jakarta.persistence.metamodel.Metamodel;
import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.DocumentEntity;

/**
 * Mọi loại chứng từ của hệ thống, đọc từ metamodel JPA như {@link DocumentIntegrityChecker}: module thêm chứng từ mới không phải đăng
 * ký gì. Các hằng của loại (mã, quyền) đọc từ một đối tượng trống của lớp, vì {@link DocumentEntity} buộc chúng không đổi theo dữ liệu.
 */
final class DocumentTypeCatalog {

    /**
     * Một loại chứng từ.
     *
     * @param amountPermission quyền phải có thêm mới thấy số tiền; null là không cần
     * @param confidentialAmount số tiền là tiền lương, không ai thấy ở danh sách chung
     * @param hasApprovalAmount có giá trị để chia ngưỡng duyệt
     * @param requiresConfiguredFlow luôn phải duyệt theo một luồng đã cấu hình
     * @param exceptionFlowTypes các loại luồng ngoại lệ
     */
    record DocumentType(
            String type,
            Class<? extends DocumentEntity> entityClass,
            String entityName,
            String permissionBase,
            @Nullable String amountPermission,
            boolean confidentialAmount,
            boolean hasApprovalAmount,
            boolean requiresConfiguredFlow,
            List<String> exceptionFlowTypes) {

        String readPermission() {
            return permissionBase + ":read";
        }

        String approvePermission() {
            return permissionBase + ":approve";
        }
    }

    private final Map<String, DocumentType> types;

    DocumentTypeCatalog(Metamodel metamodel) {
        Map<String, DocumentType> found = new TreeMap<>();
        for (EntityType<?> entity : metamodel.getEntities()) {
            Class<?> javaType = entity.getJavaType();
            if (!DocumentEntity.class.isAssignableFrom(javaType) || Modifier.isAbstract(javaType.getModifiers())) {
                continue;
            }
            Class<? extends DocumentEntity> entityClass = javaType.asSubclass(DocumentEntity.class);
            DocumentEntity blank = blank(entityClass);
            DocumentType type = new DocumentType(
                    blank.documentType(),
                    entityClass,
                    entity.getName(),
                    blank.permissionBase(),
                    blank.amountPermission(),
                    blank.confidentialAmount(),
                    overridesApprovalAmount(entityClass),
                    blank.requiresConfiguredFlow(),
                    blank.exceptionFlowTypes());
            if (found.put(type.type(), type) != null) {
                throw new IllegalStateException("Hai lớp chứng từ cùng mã loại " + type.type());
            }
        }
        this.types = Collections.unmodifiableMap(found);
    }

    Optional<DocumentType> find(String type) {
        return Optional.ofNullable(types.get(type));
    }

    /** Loại của một chứng từ đang có trong tay: chắc chắn có. */
    DocumentType require(String type) {
        return find(type).orElseThrow(() -> new IllegalStateException("Không có loại chứng từ " + type));
    }

    Collection<DocumentType> all() {
        return types.values();
    }

    /** Giá trị của đối tượng trống không nói được gì, nên hỏi lớp có ghi đè hàm trả giá trị hay không. */
    private static boolean overridesApprovalAmount(Class<? extends DocumentEntity> entityClass) {
        try {
            return entityClass.getMethod("approvalAmount").getDeclaringClass() != DocumentEntity.class;
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException(e);
        }
    }

    private static DocumentEntity blank(Class<? extends DocumentEntity> entityClass) {
        try {
            Constructor<? extends DocumentEntity> constructor = entityClass.getDeclaredConstructor();
            constructor.setAccessible(true);
            return constructor.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(
                    "Lớp chứng từ " + entityClass.getName() + " không tạo được bằng hàm khởi tạo dành cho JPA", e);
        }
    }
}
