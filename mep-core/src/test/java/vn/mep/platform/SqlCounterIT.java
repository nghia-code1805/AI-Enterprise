package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.asTenant;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.SqlCounter;
import vn.mep.testsupport.sample.SampleDocument;
import vn.mep.testsupport.sample.SampleDocumentRepository;

/**
 * {@link SqlCounter} bắt được lỗi N+1 trên PostgreSQL thật: đọc danh sách chứng từ rồi chạm từng danh sách dòng
 * (nạp lười) tốn 1 + N câu SELECT, còn {@code join fetch} chỉ tốn một câu. Mọi test dùng chung một database nên mỗi
 * test dùng tiền tố mã riêng và gọi {@code reset()} bên trong transaction (câu đặt {@code app.tenant_id} lúc mở
 * transaction cũng là một SELECT).
 */
@MepIntegrationTest
class SqlCounterIT {

    private static final int DOCUMENTS = 3;
    private static final int LINES_PER_DOCUMENT = 2;

    @Autowired
    SampleDocumentRepository repository;

    @Autowired
    TransactionTemplate tx;

    @Test
    void lazyLinesCauseOneSelectPerDocument() {
        String prefix = uniquePrefix();
        createDocumentsWithLines(prefix);

        asTenant(
                TENANT_A,
                () -> tx.execute(status -> {
                    SqlCounter.reset();

                    List<SampleDocument> documents = repository.findByCodeStartingWith(prefix);
                    assertThat(documents).hasSize(DOCUMENTS);
                    for (SampleDocument document : documents) {
                        assertThat(document.getLines().size()).isEqualTo(LINES_PER_DOCUMENT);
                    }

                    // 1 câu đọc chứng từ + 3 câu nạp dòng, mỗi chứng từ một câu.
                    SqlCounter.assertSelectCount(1 + DOCUMENTS);
                    SqlCounter.assertTotalCount(1 + DOCUMENTS);
                    SqlCounter.assertInsertCount(0);
                    SqlCounter.assertUpdateCount(0);
                    SqlCounter.assertDeleteCount(0);
                    assertThatThrownBy(() -> SqlCounter.assertSelectCount(1))
                            .isInstanceOf(AssertionError.class)
                            .hasMessageContaining("4");
                    return null;
                }));
    }

    @Test
    void fetchJoinLoadsDocumentsAndLinesInOneSelect() {
        String prefix = uniquePrefix();
        createDocumentsWithLines(prefix);

        asTenant(
                TENANT_A,
                () -> tx.execute(status -> {
                    SqlCounter.reset();

                    List<SampleDocument> documents = repository.findWithLinesByCodePrefix(prefix);
                    assertThat(documents).hasSize(DOCUMENTS);
                    for (SampleDocument document : documents) {
                        assertThat(document.getLines().size()).isEqualTo(LINES_PER_DOCUMENT);
                    }

                    SqlCounter.assertSelectCount(1);
                    SqlCounter.assertTotalCount(1);
                    return null;
                }));
    }

    @Test
    void writesAreCountedByKind() {
        String prefix = uniquePrefix();

        asTenant(
                TENANT_A,
                () -> tx.execute(status -> {
                    SqlCounter.reset();

                    SampleDocument document = new SampleDocument(prefix + "-0", new BigDecimal("1000"));
                    document.addLine(1, new BigDecimal("2.5000"));
                    repository.saveAndFlush(document);
                    document.rename(prefix + "-1");
                    repository.flush();

                    SqlCounter.assertInsertCount(2);
                    SqlCounter.assertUpdateCount(1);
                    SqlCounter.assertDeleteCount(0);
                    SqlCounter.assertSelectCount(0);
                    SqlCounter.assertTotalCount(3);
                    return null;
                }));
    }

    @Test
    void resetClearsPreviousCounts() {
        asTenant(
                TENANT_A,
                () -> tx.execute(status -> {
                    repository.findByCodeStartingWith(uniquePrefix());
                    SqlCounter.reset();

                    SqlCounter.assertTotalCount(0);
                    return null;
                }));
    }

    private void createDocumentsWithLines(String prefix) {
        asTenant(
                TENANT_A,
                () -> tx.execute(status -> {
                    for (int i = 0; i < DOCUMENTS; i++) {
                        SampleDocument document = new SampleDocument(prefix + "-" + i, new BigDecimal("1000"));
                        for (int lineNo = 1; lineNo <= LINES_PER_DOCUMENT; lineNo++) {
                            document.addLine(lineNo, new BigDecimal("2.5000"));
                        }
                        repository.save(document);
                    }
                    return null;
                }));
    }

    private static String uniquePrefix() {
        return "SC-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
