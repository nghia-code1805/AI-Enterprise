package vn.mep.platform.internal.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverter;
import io.swagger.v3.core.converter.ModelConverterContext;
import io.swagger.v3.core.util.AnnotationsUtils;
import io.swagger.v3.core.util.Json31;
import io.swagger.v3.oas.models.media.Schema;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.jspecify.annotations.Nullable;

/**
 * Làm schema OpenAPI của {@code record} nói đúng điều JSON trên dây chứa, để client TypeScript sinh từ
 * {@code docs/api/openapi.json} có kiểu chính xác (M7):
 * <ul>
 *   <li><b>{@code required}</b>: mọi thuộc tính của record đều nằm trong {@code required}. Jackson ghi cả thành phần
 *       {@code null} (lõi không đặt {@code NON_NULL}), nên thân phản hồi luôn có đủ khóa; không đánh dấu thì client sinh
 *       ra {@code field?: T} và buộc người dùng kiểm {@code undefined} vô nghĩa.</li>
 *   <li><b>Nullable</b>: thành phần gắn {@code @Nullable} của JSpecify (TYPE_USE, đọc từ
 *       {@link RecordComponent#getAnnotatedType()}) có thêm kiểu {@code "null"}: {@code type: ["string", "null"]}; kiểu
 *       {@code $ref} thành {@code anyOf: [{$ref}, {type: "null"}]}. Dạng của OpenAPI 3.1 (không dùng
 *       {@code nullable: true} của 3.0), nên converter chỉ có ý nghĩa ở chế độ 3.1 ({@code springdoc.api-docs.version}).</li>
 * </ul>
 * Phạm vi: <b>chỉ {@code record}</b> (DTO của lõi đều là record, và chỉ record mới có chú thích nullability đọc được
 * qua phản chiếu). Lớp không phải record để nguyên: không đoán {@code required} từ getter hay field.
 * <p>
 * Schema thuộc tính được <b>chép</b> trước khi thêm kiểu {@code "null"}: schema của {@code BigDecimal} là một instance
 * {@code StringSchema} dùng chung cho mọi thuộc tính tiền (cấu hình toàn cục ở {@code OpenApiConfiguration}), sửa tại
 * chỗ thì một thuộc tính tiền nullable làm mọi thuộc tính tiền khác nullable theo.
 * <p>
 * Tên thuộc tính lấy từ tên thành phần, hoặc {@code @JsonProperty} nếu có; thuộc tính bị Jackson bỏ qua
 * ({@code @JsonIgnore}) không có trong schema nên cũng không vào {@code required}.
 */
public final class NullabilityModelConverter implements ModelConverter {

    private static final String NULL_TYPE = "null";

    @Override
    public @Nullable Schema<?> resolve(
            AnnotatedType type, ModelConverterContext context, Iterator<ModelConverter> chain) {
        if (!chain.hasNext()) {
            return null;
        }
        Schema<?> resolved = chain.next().resolve(type, context, chain);
        Class<?> raw = rawClass(type.getType());
        if (resolved != null && raw != null && raw.isRecord()) {
            Schema<?> model = definedModel(resolved, context);
            if (model != null) {
                apply(model, raw);
            }
        }
        return resolved;
    }

    @Override
    public boolean isOpenapi31() {
        return true;
    }

    private static @Nullable Class<?> rawClass(@Nullable Type type) {
        if (type == null) {
            return null;
        }
        try {
            return Json31.mapper().constructType(type).getRawClass();
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /** Model đã định nghĩa của kết quả: chính nó (lần đọc đầu) hoặc schema được {@code $ref} trỏ tới. */
    private static @Nullable Schema<?> definedModel(Schema<?> resolved, ModelConverterContext context) {
        String ref = resolved.get$ref();
        if (ref != null) {
            return context.getDefinedModels().get(ref.substring(ref.lastIndexOf('/') + 1));
        }
        return resolved.getProperties() == null ? null : resolved;
    }

    private static void apply(Schema<?> model, Class<?> recordType) {
        Map<String, Schema> properties = model.getProperties();
        if (properties == null) {
            return;
        }
        Set<String> required = new TreeSet<>();
        if (model.getRequired() != null) {
            required.addAll(model.getRequired());
        }
        for (RecordComponent component : recordType.getRecordComponents()) {
            String name = propertyName(component);
            Schema<?> property = properties.get(name);
            if (property == null) {
                continue;
            }
            required.add(name);
            if (isNullable(component) && !acceptsNull(property)) {
                properties.put(name, nullable(property));
            }
        }
        model.setRequired(new ArrayList<>(required));
    }

    private static String propertyName(RecordComponent component) {
        JsonProperty annotation = component.getAnnotation(JsonProperty.class);
        return annotation != null && !annotation.value().isEmpty() ? annotation.value() : component.getName();
    }

    private static boolean isNullable(RecordComponent component) {
        return component.getAnnotatedType().isAnnotationPresent(Nullable.class);
    }

    private static boolean acceptsNull(Schema<?> property) {
        if (typesOf(property).contains(NULL_TYPE)) {
            return true;
        }
        List<Schema> alternatives = property.getAnyOf();
        return alternatives != null
                && alternatives.stream().anyMatch(item -> typesOf(item).contains(NULL_TYPE));
    }

    private static Set<String> typesOf(Schema<?> schema) {
        Set<String> types = new LinkedHashSet<>();
        Collection<String> declared = schema.getTypes();
        if (declared != null) {
            types.addAll(declared);
        }
        if (schema.getType() != null) {
            types.add(schema.getType());
        }
        return types;
    }

    /** Bản nullable của schema thuộc tính; schema gốc không bị sửa. */
    private static Schema<?> nullable(Schema<?> property) {
        Set<String> types = typesOf(property);
        if (property.get$ref() != null || types.isEmpty()) {
            Schema<?> nullSchema = new Schema<>();
            nullSchema.setTypes(Set.of(NULL_TYPE));
            Schema<?> wrapper = new Schema<>();
            wrapper.setDescription(property.getDescription());
            Schema<?> reference = property;
            if (property.get$ref() != null) {
                reference = new Schema<>();
                reference.set$ref(property.get$ref());
            }
            wrapper.setAnyOf(List.of(reference, nullSchema));
            return wrapper;
        }
        Schema<?> copy = AnnotationsUtils.clone(property, true);
        Set<String> withNull = new LinkedHashSet<>(types);
        withNull.add(NULL_TYPE);
        copy.setType(null);
        copy.setTypes(withNull);
        return copy;
    }
}
