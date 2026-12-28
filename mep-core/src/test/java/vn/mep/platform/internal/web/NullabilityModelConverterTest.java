package vn.mep.platform.internal.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.media.Schema;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import vn.mep.contracts.security.GrantResponse;
import vn.mep.contracts.security.MeResponse;

/**
 * Kiểm {@link NullabilityModelConverter} bằng {@code ModelConverters} của swagger-core ở chế độ OpenAPI 3.1, không cần
 * Spring: thành phần record nào cũng nằm trong {@code required}, thành phần {@code @Nullable} có thêm kiểu
 * {@code "null"} (kiểu {@code $ref} thì thành {@code anyOf}), và schema dùng chung không bị sửa lây.
 */
class NullabilityModelConverterTest {

    /** Thăm dò: một kiểu {@code $ref} nullable, một danh sách nullable, một chuỗi nullable và một chuỗi bắt buộc. */
    @NullMarked
    record Probe(
            @Nullable GrantResponse grant,
            @Nullable List<String> tags,
            @Nullable String note,
            String code) {}

    /** Lớp thường (không phải record): converter để nguyên. */
    @NullMarked
    public static class PlainBean {
        private @Nullable String optional;

        public @Nullable String getOptional() {
            return optional;
        }

        public void setOptional(@Nullable String optional) {
            this.optional = optional;
        }
    }

    private static Map<String, Schema> read(Class<?> type) {
        ModelConverters converters = new ModelConverters(true);
        converters.addConverter(new NullabilityModelConverter());
        return converters.readAll(type);
    }

    private static Set<String> typesOf(Schema<?> schema) {
        if (schema.getTypes() != null) {
            return new LinkedHashSet<>(schema.getTypes());
        }
        return schema.getType() == null ? Set.of() : Set.of(schema.getType());
    }

    @Test
    void everyRecordComponentIsRequired() {
        Schema<?> me = read(MeResponse.class).get("MeResponse");

        assertThat(me.getRequired())
                .containsExactlyInAnyOrder(
                        "kind",
                        "name",
                        "userId",
                        "tenantId",
                        "tenantName",
                        "displayName",
                        "permissions",
                        "grants",
                        "mfa");
    }

    @Test
    void nullableComponentsAcceptNullAndTheRestDoNot() {
        Map<String, Schema> properties =
                read(MeResponse.class).get("MeResponse").getProperties();

        assertThat(typesOf(properties.get("userId"))).containsExactly("string", "null");
        assertThat(typesOf(properties.get("tenantId"))).containsExactly("string", "null");
        assertThat(typesOf(properties.get("tenantName"))).containsExactly("string", "null");
        assertThat(typesOf(properties.get("displayName"))).containsExactly("string", "null");
        assertThat(typesOf(properties.get("name"))).containsExactly("string");
        assertThat(properties.get("userId").getFormat()).isEqualTo("uuid");
    }

    @Test
    void nullableComponentOfAnotherRecordIsNullable() {
        Schema<?> grant = read(GrantResponse.class).get("GrantResponse");

        assertThat(grant.getRequired()).containsExactlyInAnyOrder("permission", "orgUnitId");
        assertThat(typesOf((Schema<?>) grant.getProperties().get("orgUnitId"))).containsExactly("string", "null");
        assertThat(typesOf((Schema<?>) grant.getProperties().get("permission"))).containsExactly("string");
    }

    @Test
    void nullableReferenceBecomesAnyOfWithNull() {
        Map<String, Schema> probe = read(Probe.class).get("Probe").getProperties();

        Schema<?> grant = probe.get("grant");
        assertThat(grant.get$ref()).isNull();
        assertThat(grant.getAnyOf()).hasSize(2);
        assertThat(grant.getAnyOf().get(0).get$ref()).isEqualTo("#/components/schemas/GrantResponse");
        assertThat(typesOf(grant.getAnyOf().get(1))).containsExactly("null");
    }

    @Test
    void nullableArrayAcceptsNull() {
        Schema<?> tags =
                (Schema<?>) read(Probe.class).get("Probe").getProperties().get("tags");

        assertThat(typesOf(tags)).containsExactly("array", "null");
        assertThat(tags.getItems()).isNotNull();
    }

    @Test
    void sharedPropertySchemaIsNotMutated() {
        // Hai record cùng có thuộc tính chuỗi: đánh dấu nullable ở một nơi không được làm nơi kia nullable theo.
        Map<String, Schema> probe = read(Probe.class).get("Probe").getProperties();

        assertThat(typesOf(probe.get("note"))).containsExactly("string", "null");
        assertThat(typesOf(probe.get("code"))).containsExactly("string");
    }

    @Test
    void plainClassIsLeftAlone() {
        Schema<?> bean = read(PlainBean.class).get("PlainBean");

        assertThat(bean.getRequired()).isNullOrEmpty();
        assertThat(typesOf((Schema<?>) bean.getProperties().get("optional"))).containsExactly("string");
    }
}
