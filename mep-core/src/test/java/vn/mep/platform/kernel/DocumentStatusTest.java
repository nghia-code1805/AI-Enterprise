package vn.mep.platform.kernel;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/**
 * {@link DocumentStatus}: ma trận chuyển trạng thái của vòng đời chứng từ (mục 12.2). Kiểm đủ 16 cặp (nguồn, đích), kể cả cặp
 * cùng trạng thái, nên thêm trạng thái hay nới ma trận mà quên cập nhật test là đỏ. Unit test thuần.
 */
class DocumentStatusTest {

    /** Đúng năm cặp được phép (xem Javadoc của enum); mọi cặp còn lại phải bị từ chối. */
    private static final Map<DocumentStatus, Set<DocumentStatus>> ALLOWED = allowed();

    @TestFactory
    Stream<DynamicTest> everyOfTheSixteenPairsMatchesTheMatrix() {
        return Stream.of(DocumentStatus.values())
                .flatMap(from -> Stream.of(DocumentStatus.values()).map(to -> {
                    boolean expected = ALLOWED.get(from).contains(to);
                    return DynamicTest.dynamicTest(
                            from + " -> " + to + " = " + expected,
                            () -> assertThat(from.canTransitionTo(to)).isEqualTo(expected));
                }));
    }

    @Test
    void exactlyFivePairsAreAllowed() {
        long allowed = Stream.of(DocumentStatus.values())
                .flatMap(from -> Stream.of(DocumentStatus.values()).filter(from::canTransitionTo))
                .count();

        assertThat(allowed).isEqualTo(5);
        assertThat(DocumentStatus.values()).hasSize(4);
    }

    @Test
    void postedIsTerminalAndApprovedOnlyMovesToPosted() {
        assertThat(Stream.of(DocumentStatus.values()).filter(DocumentStatus.POSTED::canTransitionTo))
                .isEmpty();
        assertThat(Stream.of(DocumentStatus.values()).filter(DocumentStatus.APPROVED::canTransitionTo))
                .containsExactly(DocumentStatus.POSTED);
    }

    @Test
    void labelsAreVietnameseStatusNames() {
        assertThat(DocumentStatus.DRAFT.label()).isEqualTo("Nháp");
        assertThat(DocumentStatus.PENDING_APPROVAL.label()).isEqualTo("Chờ duyệt");
        assertThat(DocumentStatus.APPROVED.label()).isEqualTo("Đã duyệt");
        assertThat(DocumentStatus.POSTED.label()).isEqualTo("Đã ghi sổ");
    }

    private static Map<DocumentStatus, Set<DocumentStatus>> allowed() {
        Map<DocumentStatus, Set<DocumentStatus>> matrix = new EnumMap<>(DocumentStatus.class);
        matrix.put(DocumentStatus.DRAFT, EnumSet.of(DocumentStatus.PENDING_APPROVAL, DocumentStatus.APPROVED));
        matrix.put(DocumentStatus.PENDING_APPROVAL, EnumSet.of(DocumentStatus.DRAFT, DocumentStatus.APPROVED));
        matrix.put(DocumentStatus.APPROVED, EnumSet.of(DocumentStatus.POSTED));
        matrix.put(DocumentStatus.POSTED, EnumSet.noneOf(DocumentStatus.class));
        return matrix;
    }
}
