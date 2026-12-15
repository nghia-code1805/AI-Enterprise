package vn.mep.accounting.internal.posting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mep.accounting.internal.gl.LedgerLine;
import vn.mep.accounting.internal.gl.PartnerType;

/** Dựng dòng sổ cái từ quy tắc và nội dung sự kiện (ADR 0033, mục 3), không Spring, không database. */
class PostingRuleEvaluatorTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final UUID CUSTOMER = UUID.fromString("0193a000-0000-7000-8000-0000000000c1");

    private static final UUID COST_CENTRE = UUID.fromString("0193a000-0000-7000-8000-0000000000d1");

    @Test
    void buildsFixedAndFieldAccountsWithPartnerAndOrgUnit() {
        JsonNode payload = json("""
                {"total":"11000000","customerId":"%s","receivableAccount":"1311",
                 "lines":[{"revenueAccount":"5111","amount":"6000000","costCentre":"%s"},
                          {"revenueAccount":"5112","amount":4000000,"costCentre":"%s"},
                          {"revenueAccount":"5113","amount":"0"}],
                 "tax":{"vat":"1000000"}}
                """.formatted(CUSTOMER, COST_CENTRE, COST_CENTRE));
        List<PostingRuleLineSpec> rule = List.of(
                new PostingRuleLineSpec(
                        PostingSide.DEBIT,
                        null,
                        "receivableAccount",
                        "total",
                        null,
                        PartnerType.CUSTOMER,
                        "customerId",
                        null),
                new PostingRuleLineSpec(
                        PostingSide.CREDIT,
                        null,
                        "line.revenueAccount",
                        "line.amount",
                        "lines",
                        null,
                        null,
                        "line.costCentre"),
                new PostingRuleLineSpec(PostingSide.CREDIT, "33311", null, "tax.vat", null, null, null, null));

        List<LedgerLine> lines = PostingRuleEvaluator.evaluate(rule, payload);

        assertThat(lines).hasSize(4);
        assertThat(lines.get(0).accountCode()).isEqualTo("1311");
        assertThat(lines.get(0).debit()).isEqualByComparingTo("11000000");
        assertThat(lines.get(0).partnerType()).isEqualTo(PartnerType.CUSTOMER);
        assertThat(lines.get(0).partnerId()).isEqualTo(CUSTOMER);
        assertThat(lines.get(1).accountCode()).isEqualTo("5111");
        assertThat(lines.get(1).credit()).isEqualByComparingTo("6000000");
        assertThat(lines.get(1).orgUnitId()).isEqualTo(COST_CENTRE);
        assertThat(lines.get(2).accountCode()).isEqualTo("5112");
        assertThat(lines.get(2).credit()).isEqualByComparingTo("4000000");
        assertThat(lines.get(3).accountCode()).isEqualTo("33311");
        assertThat(lines.stream().map(LedgerLine::debit).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo(lines.stream().map(LedgerLine::credit).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    @Test
    void amountsMustBeWholeNonNegativeVndAndNeverFloatingPoint() {
        List<PostingRuleLineSpec> rule =
                List.of(new PostingRuleLineSpec(PostingSide.DEBIT, "981", null, "amount", null, null, null, null));

        assertThat(PostingRuleEvaluator.evaluate(rule, json("{\"amount\":\"1500000.00\"}"))
                        .get(0)
                        .debit())
                .as("số lẻ bằng 0 được nhận")
                .isEqualByComparingTo("1500000");
        assertThat(PostingRuleEvaluator.evaluate(rule, json("{\"amount\":\"1500000.00\"}"))
                        .get(0)
                        .debit()
                        .scale())
                .isZero();
        for (String bad : List.of(
                "{\"amount\":\"1500000.5\"}",
                "{\"amount\":\"-1\"}",
                "{\"amount\":\"1e999999999\"}",
                "{\"amount\":\"1e-999999999\"}",
                "{\"amount\":\"12345678901234567890\"}",
                "{\"amount\":1.5}",
                "{\"amount\":1500000.0}",
                "{\"amount\":\"abc\"}",
                "{\"amount\":true}",
                "{}")) {
            assertThatThrownBy(() -> PostingRuleEvaluator.evaluate(rule, json(bad)))
                    .as(bad)
                    .isInstanceOf(PostingFailure.class)
                    .extracting(e -> ((PostingFailure) e).errorCode().code())
                    .isEqualTo("MEP-ACC-POSTING-FIELD-INVALID");
        }
    }

    @Test
    void missingListOrWrongTypeIsAFieldError() {
        List<PostingRuleLineSpec> rule = List.of(new PostingRuleLineSpec(
                PostingSide.CREDIT,
                null,
                "line.account",
                "line.amount",
                "lines",
                PartnerType.SUPPLIER,
                "line.supplier",
                null));

        assertThatThrownBy(() -> PostingRuleEvaluator.evaluate(rule, json("{\"lines\":\"x\"}")))
                .isInstanceOf(PostingFailure.class)
                .hasMessageContaining("không phải danh sách");
        assertThatThrownBy(() -> PostingRuleEvaluator.evaluate(
                        rule,
                        json("{\"lines\":[{\"account\":\"331\",\"amount\":\"5\",\"supplier\":\"không-phải-uuid\"}]}")))
                .isInstanceOf(PostingFailure.class)
                .hasMessageContaining("phần tử 0")
                .hasMessageContaining("không phải UUID");
        assertThatThrownBy(() -> PostingRuleEvaluator.evaluate(
                        rule,
                        json("{\"lines\":[{\"account\":331,\"amount\":\"5\",\"supplier\":\"%s\"}]}"
                                .formatted(CUSTOMER))))
                .isInstanceOf(PostingFailure.class)
                .hasMessageContaining("số hiệu tài khoản");
        assertThat(PostingRuleEvaluator.evaluate(rule, json("{\"lines\":[]}"))).isEmpty();
    }

    @Test
    void theEnvelopeNeedsDocumentDateAndOrgUnit() {
        UUID document = UUID.randomUUID();
        PostingEnvelope envelope = PostingEnvelope.parse(json("""
                {"documentType":"FIN_RECEIPT","documentId":"%s","docNo":" PT-2026-000001 ","docDate":"2026-03-10",
                 "orgUnitId":"%s"}
                """.formatted(document, COST_CENTRE)));
        assertThat(envelope.documentId()).isEqualTo(document);
        assertThat(envelope.docNo()).isEqualTo("PT-2026-000001");
        assertThat(envelope.docDate()).isEqualTo(LocalDate.of(2026, 3, 10));
        assertThat(envelope.description()).isNull();

        for (String bad : List.of(
                "{\"documentId\":\"%s\",\"docDate\":\"2026-03-10\",\"orgUnitId\":\"%s\"}",
                "{\"documentType\":\"X\",\"documentId\":\"%s\",\"docDate\":\"10/03/2026\",\"orgUnitId\":\"%s\"}",
                "{\"documentType\":\"X\",\"documentId\":\"%s\",\"docDate\":\"2026-03-10\",\"orgUnitId\":1,\"x\":\"%s\"}",
                "{\"documentType\":\"\",\"documentId\":\"%s\",\"docDate\":\"2026-03-10\",\"orgUnitId\":\"%s\"}")) {
            assertThatThrownBy(() -> PostingEnvelope.parse(json(bad.formatted(document, COST_CENTRE))))
                    .as(bad)
                    .isInstanceOf(PostingFailure.class);
        }
    }

    /**
     * Chỉ đích danh (ADR 0034): id trống hoặc {@code null} là không chỉ đích danh; trường vắng hẳn (quy tắc gõ sai tên) hay
     * không phải UUID là lỗi, để sự kiện vào hàng đợi lỗi thay vì ghi sổ mà không bao giờ tự khớp.
     */
    @Test
    void aSettledDocumentIdMayBeEmptyButNeverMissingOrMalformed() {
        UUID invoice = UUID.fromString("0193a000-0000-7000-8000-0000000000e1");
        List<PostingRuleLineSpec> rule = List.of(
                new PostingRuleLineSpec(PostingSide.DEBIT, "112", null, "total", null, null, null, null),
                new PostingRuleLineSpec(
                        PostingSide.CREDIT,
                        "131",
                        null,
                        "total",
                        null,
                        PartnerType.CUSTOMER,
                        "customerId",
                        null,
                        "SAL_INVOICE",
                        "invoice.id"));
        String base = "{\"total\":\"100\",\"customerId\":\"" + CUSTOMER + "\"";

        assertThat(PostingRuleEvaluator.evaluate(rule, json(base + ",\"invoice\":{\"id\":\"" + invoice + "\"}}"))
                        .get(1)
                        .settles())
                .satisfies(settled -> {
                    assertThat(settled).isNotNull();
                    assertThat(settled.docType()).isEqualTo("SAL_INVOICE");
                    assertThat(settled.docId()).isEqualTo(invoice);
                });
        for (String empty :
                List.of(",\"invoice\":{\"id\":null}}", ",\"invoice\":{\"id\":\" \"}}", ",\"invoice\":null}")) {
            assertThat(PostingRuleEvaluator.evaluate(rule, json(base + empty))
                            .get(1)
                            .settles())
                    .as(empty)
                    .isNull();
        }
        for (String bad : List.of("}", ",\"invoice\":{}}", ",\"invoice\":{\"id\":\"x\"}}", ",\"invoice\":\"x\"}")) {
            assertThatThrownBy(() -> PostingRuleEvaluator.evaluate(rule, json(base + bad)))
                    .as(bad)
                    .isInstanceOf(PostingFailure.class)
                    .extracting(e -> ((PostingFailure) e).errorCode().code())
                    .isEqualTo("MEP-ACC-POSTING-FIELD-INVALID");
        }
    }

    @Test
    void fieldPathsAreDottedNamesOnly() {
        assertThat(FieldPaths.isValid("total")).isTrue();
        assertThat(FieldPaths.isValid("line.tax.vat")).isTrue();
        assertThat(FieldPaths.isValid("a.b.c.d")).isTrue();
        assertThat(FieldPaths.isValid("a.b.c.d.e")).as("tối đa bốn cấp").isFalse();
        assertThat(FieldPaths.isValid("a+b")).isFalse();
        assertThat(FieldPaths.isValid("a[0]")).isFalse();
        assertThat(FieldPaths.isValid("${customer.account}")).isFalse();
        assertThat(FieldPaths.isValid("")).isFalse();
        assertThat(FieldPaths.isValid(null)).isFalse();
    }

    private static JsonNode json(String text) {
        return JSON.readTree(text);
    }
}
