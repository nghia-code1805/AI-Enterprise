package vn.mep.platform.internal.web;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.constraints.AssertFalse;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Null;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.hibernate.validator.constraints.Length;
import org.hibernate.validator.constraints.Range;
import org.hibernate.validator.constraints.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Bundle {@code ValidationMessages.properties} thay thông điệp tiếng Anh mặc định của Hibernate Validator bằng tiếng
 * Việt (ADR 0014): thông điệp đứng sau tên field ở {@code errors[]}, nên mọi ràng buộc thường dùng phải có câu tiếng
 * Việt, kể cả ràng buộc của chính Hibernate Validator ({@code @Length}, {@code @Range}, {@code @UUID}). Test chạy với
 * locale tiếng Anh để chứng minh client gửi {@code Accept-Language} nào cũng nhận tiếng Việt.
 */
class ValidationMessagesTest {

    private static ValidatorFactory validatorFactory;
    private static Locale previousLocale;

    @BeforeAll
    static void englishLocaleAndDefaultValidator() {
        previousLocale = Locale.getDefault();
        Locale.setDefault(Locale.ENGLISH);
        validatorFactory = Validation.buildDefaultValidatorFactory();
    }

    @AfterAll
    static void restoreLocale() {
        validatorFactory.close();
        Locale.setDefault(previousLocale);
    }

    @Test
    void nullAndBooleanConstraintsHaveVietnameseMessages() {
        Map<String, String> messages = messagesOf(new Booleans("có", false, true));

        assertThat(messages)
                .containsEntry("mustBeNull", "phải để trống")
                .containsEntry("mustBeTrue", "phải là đúng")
                .containsEntry("mustBeFalse", "phải là sai");
    }

    @Test
    void hibernateValidatorConstraintsHaveVietnameseMessages() {
        Map<String, String> messages = messagesOf(new Texts("a", 12, "không-phải-uuid"));

        assertThat(messages)
                .containsEntry("code", "độ dài phải từ 2 đến 5")
                .containsEntry("level", "phải từ 1 đến 9")
                .containsEntry("reference", "không phải UUID hợp lệ");
    }

    private static Map<String, String> messagesOf(Object bean) {
        Validator validator = validatorFactory.getValidator();
        return validator.validate(bean).stream()
                .collect(Collectors.toMap(
                        violation -> violation.getPropertyPath().toString(), ConstraintViolation::getMessage));
    }

    record Booleans(
            @Null String mustBeNull,
            @AssertTrue boolean mustBeTrue,
            @AssertFalse boolean mustBeFalse) {}

    record Texts(
            @Length(min = 2, max = 5) String code,
            @Range(min = 1, max = 9) int level,
            @UUID String reference) {}
}
