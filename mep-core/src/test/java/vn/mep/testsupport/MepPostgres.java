package vn.mep.testsupport;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * PostgreSQL 17 dùng chung cho mọi test tích hợp trong một lần chạy: khởi động một lần khi lớp được nạp rồi giữ
 * đến hết JVM (Ryuk dọn container). Container chạy các script ở {@code infra/db/init} (tạo ba role) giống hệt
 * môi trường dev ở {@code docker-compose.yml}, nên test thấy đúng role và quyền như ứng dụng thật.
 * <p>
 * Lớp chỉ được nạp khi một test thật sự chạy, nên máy không có Docker không bị kéo vào (test tự bỏ qua trước đó).
 */
public final class MepPostgres {

    /** Role chạy Flyway, chủ mọi schema và bảng. */
    public static final String OWNER = "mep_owner";

    /** Role ứng dụng kết nối, chỉ có DML và chịu Row-Level Security. */
    public static final String APP = "mep_app";

    /** Role báo cáo, chỉ đọc. */
    public static final String READONLY = "mep_readonly";

    private static final String IMAGE = "postgres:17-alpine";
    private static final String INIT_DIR = "infra/db/init";
    private static final String CONTAINER_INIT_DIR = "/docker-entrypoint-initdb.d/";

    /** Đủ cho nhiều context Spring cùng sống trong một lượt chạy (mỗi context một pool tối đa 5 kết nối). */
    private static final int MAX_CONNECTIONS = 200;

    private static final PostgreSQLContainer CONTAINER = start();

    private MepPostgres() {}

    /** JDBC URL của container; mọi role dùng chung URL này. */
    public static String jdbcUrl() {
        return CONTAINER.getJdbcUrl();
    }

    /** JdbcTemplate kết nối bằng {@code user}; mật khẩu của role dev/test trùng tên role. */
    public static JdbcTemplate jdbcAs(String user) {
        return jdbc(user, user);
    }

    /**
     * JdbcTemplate kết nối bằng superuser của container (người dùng khởi tạo do Testcontainers đặt). Chỉ để test
     * chứng minh một role như vậy bị từ chối; ứng dụng và test thường không bao giờ dùng role này.
     */
    public static JdbcTemplate jdbcAsSuperuser() {
        return jdbc(CONTAINER.getUsername(), CONTAINER.getPassword());
    }

    private static JdbcTemplate jdbc(String user, String password) {
        return new JdbcTemplate(new SimpleDriverDataSource(new org.postgresql.Driver(), jdbcUrl(), user, password));
    }

    private static PostgreSQLContainer start() {
        PostgreSQLContainer container = new PostgreSQLContainer(IMAGE);
        // Mặc định max_connections=100 (97 cho role thường). Mỗi context Spring được cache giữ một pool Hikari
        // tối đa 5 kết nối (MepTestDatabaseConfiguration); trước M6 pool là 10 kết nối cố định và mười context đã làm
        // SchemaLintIT và SchemaMigrationIT, chạy sau cùng, báo "remaining connection slots are reserved". Giữ
        // fsync=off như lệnh mặc định của Testcontainers.
        container.withCommand("postgres", "-c", "fsync=off", "-c", "max_connections=" + MAX_CONNECTIONS);
        for (Path script : initScripts()) {
            container.withCopyFileToContainer(
                    MountableFile.forHostPath(script), CONTAINER_INIT_DIR + script.getFileName());
        }
        container.start();
        return container;
    }

    /** Các file {@code *.sql} trong {@code infra/db/init}, xếp theo tên (cũng là thứ tự image postgres chạy). */
    private static List<Path> initScripts() {
        Path dir = findInitDir();
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(file -> file.getFileName().toString().endsWith(".sql"))
                    .sorted()
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException("Không đọc được thư mục script khởi tạo database: " + dir, e);
        }
    }

    /** Đi từ thư mục làm việc lên cha cho tới khi thấy {@code infra/db/init} (Maven chạy test ở thư mục module). */
    private static Path findInitDir() {
        List<Path> tried = new ArrayList<>();
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path candidate = dir.resolve(INIT_DIR);
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
            tried.add(candidate);
        }
        throw new IllegalStateException("Không thấy thư mục " + INIT_DIR + "; đã dò: " + tried);
    }
}
