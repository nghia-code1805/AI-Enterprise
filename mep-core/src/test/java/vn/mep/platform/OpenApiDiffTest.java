package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Hai hàm hỗ trợ của {@link OpenApiDocumentIT}: liệt kê chỗ lệch bằng JSON pointer và nhận ra đường dẫn của test. */
class OpenApiDiffTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static JsonNode json(String text) {
        return JSON.readTree(text);
    }

    @Test
    void identicalDocumentsHaveNoDifferences() {
        JsonNode document = json("{\"a\":{\"b\":[1,2,{\"c\":true}]}}");

        assertThat(OpenApiDiff.differences(document, json(document.toString()), 50))
                .isEmpty();
    }

    @Test
    void differencesAreJsonPointersOfChangedMissingAndExtraNodes() {
        JsonNode expected = json("{\"a\":{\"b\":1,\"gone\":2},\"list\":[1,2,3],\"keep\":\"x\"}");
        JsonNode actual = json("{\"a\":{\"b\":9,\"added\":2},\"list\":[1,5],\"keep\":\"x\"}");

        assertThat(OpenApiDiff.differences(expected, actual, 50))
                .containsExactlyInAnyOrder("/a/b", "/a/gone", "/a/added", "/list/1", "/list/2");
    }

    @Test
    void pointersEscapeSlashAndTilde() {
        JsonNode expected = json("{\"paths\":{\"/api/me\":{\"get\":1}}}");
        JsonNode actual = json("{\"paths\":{\"/api/me\":{\"get\":2}}}");

        assertThat(OpenApiDiff.differences(expected, actual, 50)).containsExactly("/paths/~1api~1me/get");
    }

    @Test
    void reportAtMostTheGivenNumberOfDifferences() {
        StringBuilder expected = new StringBuilder("{");
        StringBuilder actual = new StringBuilder("{");
        for (int i = 0; i < 80; i++) {
            expected.append(i == 0 ? "" : ",").append("\"k").append(i).append("\":1");
            actual.append(i == 0 ? "" : ",").append("\"k").append(i).append("\":2");
        }
        expected.append('}');
        actual.append('}');

        List<String> differences = OpenApiDiff.differences(json(expected.toString()), json(actual.toString()), 50);

        assertThat(differences).hasSize(50).doesNotHaveDuplicates();
    }

    @Test
    void testOnlyPathsAreRecognised() {
        JsonNode document = json("{\"paths\":{\"/api/me\":{},\"/api/test/money-probe\":{},\"/api/updates\":{}}}");

        assertThat(OpenApiDiff.nonCorePaths(document)).containsExactly("/api/test/money-probe");
        assertThat(OpenApiDiff.nonCorePaths(json("{\"paths\":{\"/api/me\":{}}}")))
                .isEmpty();
    }
}
