package vn.mep.platform.kernel;

import java.lang.reflect.Member;
import java.util.EnumSet;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.generator.BeforeExecutionGenerator;
import org.hibernate.generator.EventType;
import org.hibernate.generator.GeneratorCreationContext;
import org.jspecify.annotations.Nullable;

/**
 * Bộ sinh của {@link UuidV7Generated}: cấp {@link Ids#newId()} (UUID v7, cùng bộ sinh với {@code @UuidGenerator(style =
 * VERSION_7)} trước đây) khi thực thể chưa có id, và <b>giữ id đã có</b> thay vì ghi đè. {@link
 * #allowAssignedIdentifiers()} cho phép {@code persist} thực thể mang sẵn id mà không bị coi là "detached".
 */
public final class UuidV7Generator implements BeforeExecutionGenerator {

    /** Hibernate tạo bộ sinh qua hàm dựng này (theo {@code @IdGeneratorType}). */
    public UuidV7Generator(UuidV7Generated annotation, Member member, GeneratorCreationContext context) {}

    @Override
    public EnumSet<EventType> getEventTypes() {
        return EnumSet.of(EventType.INSERT);
    }

    @Override
    public Object generate(
            SharedSessionContractImplementor session,
            Object owner,
            @Nullable Object currentValue,
            EventType eventType) {
        return currentValue != null ? currentValue : Ids.newId();
    }

    @Override
    public boolean allowAssignedIdentifiers() {
        return true;
    }
}
