package vn.mep.accounting.internal.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;

/**
 * Danh mục tài khoản TT99 do migration nạp (ADR 0029) đúng Phụ lục II của Thông tư 99/2025/TT-BTC, mục A. Ghim **tập số hiệu** (không
 * chỉ số đếm: thêm một tài khoản và bỏ một tài khoản khác vẫn ra cùng tổng) bằng {@code tt99/phu-luc-ii.csv}, kèm vài sự kiện
 * độc lập với tập đó để một lần sửa file ghim sai vẫn bị bắt. Các dòng test khác nạp vào cùng bảng ({@code source_doc = 'test'},
 * số hiệu 99x) bị loại, nếu không số đếm phụ thuộc thứ tự chạy.
 */
@MepIntegrationTest
class SystemAccountCatalogIT {

    private record Row(String code, int level, String parent, String name) {}

    @Test
    void theLoadedCatalogIsExactlyAnnexTwoOfCircular99() throws IOException {
        Map<String, Row> expected = new TreeMap<>();
        for (String line : new ClassPathResource("tt99/phu-luc-ii.csv")
                .getContentAsString(StandardCharsets.UTF_8)
                .split("\n")) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] f = line.split(";", 4);
            expected.put(f[0], new Row(f[0], Integer.parseInt(f[1]), f[2].isEmpty() ? null : f[2], f[3]));
        }

        Map<String, Row> actual = new TreeMap<>();
        MepPostgres.jdbcAs(MepPostgres.OWNER)
                .query(
                        "select code, account_level, parent_code, name from acc.system_account where source_doc <> 'test'",
                        rs -> {
                            actual.put(
                                    rs.getString("code"),
                                    new Row(
                                            rs.getString("code"),
                                            rs.getInt("account_level"),
                                            rs.getString("parent_code"),
                                            rs.getString("name")));
                        });

        assertThat(actual.keySet()).containsExactlyElementsOf(expected.keySet());
        assertThat(actual).isEqualTo(expected);
    }

    @Test
    void theCatalogMatchesWhatTheSpecSaysAboutCircular99() {
        Map<String, Row> rows = new TreeMap<>();
        MepPostgres.jdbcAs(MepPostgres.OWNER)
                .query(
                        "select code, account_level, parent_code, name from acc.system_account where source_doc <> 'test'",
                        rs -> {
                            rows.put(
                                    rs.getString("code"),
                                    new Row(
                                            rs.getString("code"),
                                            rs.getInt("account_level"),
                                            rs.getString("parent_code"),
                                            rs.getString("name")));
                        });
        List<String> levelOne = rows.values().stream()
                .filter(r -> r.level() == 1)
                .map(Row::code)
                .toList();

        // 71 tài khoản cấp 1 (mục 14); cấp n có n + 2 chữ số và cha là cấp trước bớt một chữ số
        assertThat(levelOne).hasSize(71);
        assertThat(rows.values()).allSatisfy(r -> {
            assertThat(r.code()).hasSize(r.level() + 2);
            if (r.level() == 1) {
                assertThat(r.parent()).isNull();
            } else {
                assertThat(r.parent()).isEqualTo(r.code().substring(0, r.code().length() - 1));
                assertThat(rows).containsKey(r.parent());
            }
        });
        // đã bỏ khỏi TT99, không còn trong danh mục
        assertThat(rows.keySet()).doesNotContainAnyElementsOf(Set.of("161", "417", "441", "461", "466", "611", "631"));
        // giữ nguyên (sản xuất và giá thành)
        assertThat(levelOne).contains("154", "621", "622", "627", "632");
        // tên đổi so với TT200
        assertThat(rows.get("112").name()).isEqualTo("Tiền gửi không kỳ hạn");
        assertThat(rows.get("155").name()).isEqualTo("Sản phẩm");
        assertThat(rows.get("242").name()).isEqualTo("Chi phí chờ phân bổ");
        // thêm mới
        assertThat(rows.get("6275")).isNotNull();
        assertThat(rows.get("6275").parent()).isEqualTo("627");
        assertThat(levelOne).contains("215", "332");
        // số lượng theo cấp
        Map<Integer, Long> perLevel =
                rows.values().stream().collect(Collectors.groupingBy(Row::level, Collectors.counting()));
        assertThat(perLevel)
                .containsEntry(1, 71L)
                .containsEntry(2, 101L)
                .containsEntry(3, 10L)
                .containsEntry(4, 2L);
        // không dòng nào đã hết hiệu lực khi mới nạp
        List<String> expired = new ArrayList<>();
        MepPostgres.jdbcAs(MepPostgres.OWNER)
                .query(
                        "select code from acc.system_account where source_doc <> 'test' and effective_to is not null",
                        rs -> {
                            expired.add(rs.getString("code"));
                        });
        assertThat(expired).isEmpty();
    }
}
