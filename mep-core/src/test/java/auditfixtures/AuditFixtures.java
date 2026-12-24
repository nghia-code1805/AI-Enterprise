package auditfixtures;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.util.ArrayList;
import java.util.List;
import vn.mep.platform.kernel.AuditRedacted;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.BaseEntity;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Thực thể mẫu để dựng {@code Metadata} của Hibernate trong test kiểm tra lúc khởi động của nhật ký thay đổi
 * ({@code AuditHibernateConfigurationTest}): một mẫu hợp lệ và các mẫu vi phạm từng điều kiện của {@link AuditTrail}.
 * <p>
 * Cố ý đặt ngoài gói {@code vn.mep}: Spring Boot quét {@code @Entity} dưới {@code vn.mep} cho mọi IT, mà các mẫu vi phạm ở
 * đây phải làm lõi từ chối khởi động nếu bị quét nhầm. Chỉ test này tự dựng {@code Metadata} từ chúng, không bao giờ vào
 * {@code EntityManagerFactory} của ứng dụng. Trường để mức gói để không dính cảnh báo trường private không dùng.
 */
public final class AuditFixtures {

    private AuditFixtures() {}

    /** Hợp lệ: kế thừa {@code TenantEntity}, {@code @Table} có schema, không collection. */
    @Entity
    @Table(schema = "tst", name = "fx_good")
    @AuditTrail
    public static class Good extends TenantEntity {}

    /** Hợp lệ, có một trường không được ghi giá trị vào nhật ký. */
    @Entity
    @Table(schema = "tst", name = "fx_redacted")
    @AuditTrail
    public static class Redacted extends TenantEntity {

        @AuditRedacted
        @Column(name = "secret")
        String secret = "";

        @Column(name = "shown")
        String shown = "";
    }

    /** Vi phạm: không kế thừa {@code TenantEntity} (không có {@code tenant_id}). */
    @Entity
    @Table(schema = "tst", name = "fx_plain")
    @AuditTrail
    public static class NotTenant extends BaseEntity {}

    /** Vi phạm: {@code @Table} không khai schema. */
    @Entity
    @Table(name = "fx_no_schema")
    @AuditTrail
    public static class NoSchema extends TenantEntity {}

    /** Không gắn {@code @AuditTrail}: bỏ qua dù có collection sở hữu. */
    @Entity
    @Table(schema = "tst", name = "fx_not_audited")
    public static class NotAudited extends TenantEntity {

        @ElementCollection
        @CollectionTable(schema = "tst", name = "fx_not_audited_tag")
        List<String> tags = new ArrayList<>();
    }

    /** Vi phạm: {@code @ElementCollection}. */
    @Entity
    @Table(schema = "tst", name = "fx_element")
    @AuditTrail
    public static class ElementCollectionOwner extends TenantEntity {

        @ElementCollection
        @CollectionTable(schema = "tst", name = "fx_element_tag")
        List<String> tags = new ArrayList<>();
    }

    /** Thực thể đích của các liên kết trong mẫu dưới đây. */
    @Entity
    @Table(schema = "tst", name = "fx_child")
    public static class Child extends TenantEntity {}

    /** Vi phạm: {@code @ManyToMany} phía sở hữu. */
    @Entity
    @Table(schema = "tst", name = "fx_many")
    @AuditTrail
    public static class ManyToManyOwner extends TenantEntity {

        @ManyToMany
        @JoinTable(schema = "tst", name = "fx_many_link")
        List<Child> children = new ArrayList<>();
    }

    /** Vi phạm: {@code @OneToMany} một chiều với {@code @JoinColumn} (khóa ngoại nằm ở bảng con, do cha ghi). */
    @Entity
    @Table(schema = "tst", name = "fx_one_to_many")
    @AuditTrail
    public static class JoinColumnOwner extends TenantEntity {

        @OneToMany
        @JoinColumn(name = "owner_id")
        List<Child> children = new ArrayList<>();
    }

    /** Hợp lệ: collection nghịch đảo ({@code mappedBy}), thay đổi của nó là thay đổi của {@link InverseChild}. */
    @Entity
    @Table(schema = "tst", name = "fx_inverse")
    @AuditTrail
    public static class InverseOwner extends TenantEntity {

        @OneToMany(mappedBy = "parent")
        List<InverseChild> children = new ArrayList<>();
    }

    /** Phía sở hữu của liên kết với {@link InverseOwner}. */
    @Entity
    @Table(schema = "tst", name = "fx_inverse_child")
    public static class InverseChild extends TenantEntity {

        @ManyToOne
        InverseOwner parent;
    }

    /** Giá trị nhúng mang một collection sở hữu. */
    @Embeddable
    public static class Tags {

        @ElementCollection
        @CollectionTable(schema = "tst", name = "fx_embedded_tag")
        List<String> items = new ArrayList<>();
    }

    /** Vi phạm: collection sở hữu nằm trong {@code @Embeddable}. */
    @Entity
    @Table(schema = "tst", name = "fx_embedded")
    @AuditTrail
    public static class EmbeddedCollectionOwner extends TenantEntity {

        @Embedded
        Tags tags = new Tags();
    }
}
