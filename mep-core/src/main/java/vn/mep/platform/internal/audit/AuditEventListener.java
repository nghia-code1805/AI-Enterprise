package vn.mep.platform.internal.audit;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.event.spi.PostDeleteEvent;
import org.hibernate.event.spi.PostDeleteEventListener;
import org.hibernate.event.spi.PostInsertEvent;
import org.hibernate.event.spi.PostInsertEventListener;
import org.hibernate.event.spi.PostUpdateEvent;
import org.hibernate.event.spi.PostUpdateEventListener;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.proxy.HibernateProxy;
import org.hibernate.type.Type;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import vn.mep.platform.internal.json.PlatformJson;
import vn.mep.platform.internal.security.ServiceClient;
import vn.mep.platform.internal.security.SystemActor;
import vn.mep.platform.internal.web.TraceIds;
import vn.mep.platform.kernel.AuditRedacted;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Nghe sự kiện thêm, sửa, xóa của Hibernate và dựng dòng nhật ký cho thực thể gắn {@link AuditTrail} (mục 9, ADR 0017). Chỉ
 * <b>dựng và gom</b> dòng; {@link AuditWriter} ghi chúng vào {@code plt.audit_log} trong cùng transaction, trước commit.
 * Là listener "post" (chạy sau khi câu {@code insert/update/delete} của thực thể đã thực thi, trong lúc flush), không phải
 * listener "post-commit".
 * <p>
 * Nội dung {@code changes}: khóa là tên thuộc tính Java; thêm {@code {"p":{"new":v}}}, sửa chỉ thuộc tính đổi
 * {@code {"p":{"old":a,"new":b}}}, xóa {@code {"p":{"old":v}}}. Bỏ {@code tenantId} (đã có cột {@code tenant_id}),
 * {@code version}, {@code createdAt}, {@code createdBy}, {@code updatedAt}, {@code updatedBy} và collection (collection
 * sở hữu bị từ chối lúc khởi động, xem {@code AuditHibernateConfiguration}); quan hệ nhiều-một ghi id của thực thể đích
 * (không nạp proxy); giá trị
 * ghi bằng {@link PlatformJson} ({@code BigDecimal} là chuỗi, ngày giờ ISO-8601). Lần sửa mà không còn thuộc tính nào đổi sau
 * khi bỏ các thuộc tính trên (ví dụ chỉ tăng {@code version}) không ghi dòng nào. Giá trị cũ lấy từ trạng thái Hibernate đã
 * nạp (thực thể tách rời lưu bằng {@code merge} thì là trạng thái hiện có trong database). Lần sửa mà Hibernate không có
 * trạng thái cũ (ví dụ {@code Session.update} một thực thể tách rời không nạp lại) <b>ném {@link IllegalStateException}</b>
 * làm flush thất bại, thay vì ghi một dòng thiếu {@code old}. Thuộc tính gắn {@link AuditRedacted} ghi {@code "***"} thay cho giá
 * trị khác {@code null} (ADR 0056).
 * <p>
 * Người thực hiện lấy từ {@link TenantContext} (id) và principal của {@code SecurityContext} (loại: {@link CurrentUser} là
 * {@code USER}, {@link SystemActor} là {@code SYSTEM}, {@link ServiceClient} là {@code SERVICE}; không có principal thì
 * {@code SYSTEM} nếu id là người dùng hệ thống, còn lại {@code USER}); "từ đâu" lấy từ {@link AuditOrigin}; {@code traceId}
 * từ MDC; thời điểm từ {@link Clock}.
 */
final class AuditEventListener implements PostInsertEventListener, PostUpdateEventListener, PostDeleteEventListener {

    /**
     * Thuộc tính của {@code TenantEntity}/{@code BaseEntity} đã có cột riêng ({@code tenantId} là cột {@code tenant_id} của
     * chính dòng nhật ký), không đáng ghi vào mỗi dòng nhật ký.
     */
    private static final Set<String> EXCLUDED_PROPERTIES =
            Set.of("tenantId", "version", "createdAt", "createdBy", "updatedAt", "updatedBy");

    /** Ghi thay cho giá trị của thuộc tính {@link AuditRedacted}. */
    static final String REDACTED = "***";

    /** Độ rộng cột {@code trace_id}. */
    private static final int MAX_TRACE_ID_LENGTH = 32;

    private final AuditWriter writer;
    private final Clock clock;
    private final PlatformJson json;

    /** Tên thực thể Hibernate của lớp {@link AuditTrail} → {@code <schema>.<bảng>}. */
    private final Map<String, String> entityTypes;

    /** Tên thực thể Hibernate → tên các thuộc tính {@link AuditRedacted}; thực thể không có thì không có khóa. */
    private final Map<String, Set<String>> redactedProperties;

    AuditEventListener(
            AuditWriter writer,
            Clock clock,
            PlatformJson json,
            Map<String, String> entityTypes,
            Map<String, Set<String>> redactedProperties) {
        this.writer = writer;
        this.clock = clock;
        this.json = json;
        this.entityTypes = Map.copyOf(entityTypes);
        this.redactedProperties = Map.copyOf(redactedProperties);
    }

    @Override
    public void onPostInsert(PostInsertEvent event) {
        String entityType = entityTypes.get(event.getPersister().getEntityName());
        if (entityType == null) {
            return;
        }
        Map<String, Map<String, @Nullable Object>> changes = new LinkedHashMap<>();
        EntityPersister persister = event.getPersister();
        Object[] state = event.getState();
        for (int i = 0; i < state.length; i++) {
            if (isRecorded(persister, i)) {
                changes.put(
                        persister.getPropertyNames()[i],
                        change(false, null, true, jsonValue(event.getSession(), persister, i, state[i])));
            }
        }
        enqueue(event.getSession(), event.getEntity(), event.getId(), entityType, "INSERT", changes);
    }

    @Override
    public void onPostUpdate(PostUpdateEvent event) {
        String entityType = entityTypes.get(event.getPersister().getEntityName());
        if (entityType == null) {
            return;
        }
        Map<String, Map<String, @Nullable Object>> changes = new LinkedHashMap<>();
        EntityPersister persister = event.getPersister();
        Object[] state = event.getState();
        Object @Nullable [] oldState = event.getOldState();
        if (oldState == null) {
            // Ghi một dòng chỉ có "new" là nhật ký thiếu giá trị cũ mà không báo: thà làm flush thất bại.
            throw new IllegalStateException(
                    "Hibernate không có trạng thái cũ của thực thể " + entityType + " " + event.getId()
                            + " nên không ghi được giá trị cũ vào nhật ký thay đổi. Nạp thực thể rồi sửa trong phiên"
                            + " (find rồi đổi thuộc tính, hoặc merge) thay vì cập nhật thực thể tách rời không nạp lại.");
        }
        for (int i = 0; i < state.length; i++) {
            if (!isRecorded(persister, i)) {
                continue;
            }
            if (!persister.getPropertyTypes()[i].isEqual(oldState[i], state[i], event.getFactory())) {
                changes.put(
                        persister.getPropertyNames()[i],
                        change(
                                true,
                                jsonValue(event.getSession(), persister, i, oldState[i]),
                                true,
                                jsonValue(event.getSession(), persister, i, state[i])));
            }
        }
        if (changes.isEmpty()) {
            return;
        }
        enqueue(event.getSession(), event.getEntity(), event.getId(), entityType, "UPDATE", changes);
    }

    @Override
    public void onPostDelete(PostDeleteEvent event) {
        String entityType = entityTypes.get(event.getPersister().getEntityName());
        if (entityType == null) {
            return;
        }
        Map<String, Map<String, @Nullable Object>> changes = new LinkedHashMap<>();
        EntityPersister persister = event.getPersister();
        Object @Nullable [] deletedState = event.getDeletedState();
        if (deletedState != null) {
            for (int i = 0; i < deletedState.length; i++) {
                if (isRecorded(persister, i)) {
                    changes.put(
                            persister.getPropertyNames()[i],
                            change(true, jsonValue(event.getSession(), persister, i, deletedState[i]), false, null));
                }
            }
        }
        enqueue(event.getSession(), event.getEntity(), event.getId(), entityType, "DELETE", changes);
    }

    /** Dòng nhật ký cho thực thể đã thực thi thay đổi: dựng ngữ cảnh (người, nguồn, trace, giờ) rồi gom vào hàng chờ của phiên. */
    private void enqueue(
            SharedSessionContractImplementor session,
            Object entity,
            Object id,
            String entityType,
            String action,
            Map<String, Map<String, @Nullable Object>> changes) {
        @Nullable UUID tenantId = entity instanceof TenantEntity tenantEntity ? tenantEntity.getTenantId() : null;
        if (tenantId == null) {
            throw new IllegalStateException("Thực thể " + entityType
                    + " gắn @AuditTrail nhưng không có tenant: nhật ký thay đổi cần tenant_id.");
        }
        if (!(id instanceof UUID entityId)) {
            throw new IllegalStateException(
                    "Thực thể " + entityType + " gắn @AuditTrail phải có khóa chính uuid, nhưng id là "
                            + (id == null ? "null" : id.getClass().getName()) + ".");
        }
        UUID actorId = TenantContext.currentUserId()
                .orElseThrow(() -> new IllegalStateException("Không xác định được người thực hiện thay đổi của "
                        + entityType + ": ngoài mọi phạm vi TenantContext."));
        @Nullable AuditOrigin origin = AuditOrigin.current().orElse(null);
        writer.enqueue(
                session,
                new AuditEntry(
                        tenantId,
                        clock.instant(),
                        actorId,
                        actorKind(actorId),
                        origin == null ? null : origin.source(),
                        origin == null ? null : origin.clientIp(),
                        traceId(),
                        entityType,
                        entityId,
                        action,
                        json.write(changes)));
    }

    /** Thuộc tính đáng ghi: không nằm trong danh sách bỏ và không phải collection. */
    private static boolean isRecorded(EntityPersister persister, int index) {
        // Thuộc tính không ghi cũng không sửa được qua JPA là giá trị database tự sinh (search_text), không phải thay
        // đổi của ai.
        return !EXCLUDED_PROPERTIES.contains(persister.getPropertyNames()[index])
                && (persister.getPropertyInsertability()[index] || persister.getPropertyUpdateability()[index])
                && !persister.getPropertyTypes()[index].isCollectionType();
    }

    /** Giá trị đưa vào JSON: thuộc tính bị che thành {@link #REDACTED}, quan hệ nhiều-một thành id (không nạp proxy), còn lại là chính giá trị. */
    private @Nullable Object jsonValue(
            SharedSessionContractImplementor session, EntityPersister persister, int index, @Nullable Object value) {
        if (value == null) {
            return null;
        }
        if (redactedProperties
                .getOrDefault(persister.getEntityName(), Set.of())
                .contains(persister.getPropertyNames()[index])) {
            return REDACTED;
        }
        Type type = persister.getPropertyTypes()[index];
        if (!type.isEntityType()) {
            return value;
        }
        if (value instanceof HibernateProxy proxy) {
            return proxy.getHibernateLazyInitializer().getInternalIdentifier();
        }
        return session.getFactory().getPersistenceUnitUtil().getIdentifier(value);
    }

    /** {@code {"old":…,"new":…}} chỉ gồm vế có mặt; giá trị {@code null} vẫn ghi ({@code "new":null} khác với thiếu vế). */
    private static Map<String, @Nullable Object> change(
            boolean hasOld, @Nullable Object oldValue, boolean hasNew, @Nullable Object newValue) {
        Map<String, @Nullable Object> change = new LinkedHashMap<>();
        if (hasOld) {
            change.put("old", oldValue);
        }
        if (hasNew) {
            change.put("new", newValue);
        }
        return change;
    }

    private static String actorKind(UUID actorId) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        @Nullable Object principal = authentication == null ? null : authentication.getPrincipal();
        if (principal instanceof CurrentUser) {
            return "USER";
        }
        if (principal instanceof SystemActor) {
            return "SYSTEM";
        }
        if (principal instanceof ServiceClient) {
            return "SERVICE";
        }
        // Không có principal (code chạy ngoài request và worker, ví dụ test): theo người dùng của TenantContext.
        return TenantContext.SYSTEM_USER_ID.equals(actorId) ? "SYSTEM" : "USER";
    }

    private static @Nullable String traceId() {
        String traceId = MDC.get(TraceIds.MDC_KEY);
        if (traceId == null || traceId.length() <= MAX_TRACE_ID_LENGTH) {
            return traceId;
        }
        return traceId.substring(0, MAX_TRACE_ID_LENGTH);
    }
}
