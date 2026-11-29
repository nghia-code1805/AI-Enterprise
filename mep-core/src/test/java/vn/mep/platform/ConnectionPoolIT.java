package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepTestDatabaseConfiguration;

/**
 * Pool kết nối khai tường minh ở {@code application.yml} (ADR 0014): mỗi {@code POST} của người dùng giữ một kết nối
 * suốt request nên kích thước pool và thời gian chờ kết nối là hành vi cần ghim, không để rơi về mặc định của Hikari
 * (chờ 30 giây rồi 500). Chờ quá {@code connection-timeout} thì {@code ApiProblems} đổi lỗi thành 503
 * {@code MEP-API-BUSY}. {@code connection-timeout} của Hikari là số mili giây: dạng "5s" làm context không khởi động
 * được, nên test này cũng giữ cho khóa không bị đổi sang dạng thời lượng.
 * <p>
 * Trong test, {@link MepTestDatabaseConfiguration} thu pool còn 5 kết nối (mỗi context Spring giữ một pool, nhiều context
 * cùng sống); mặc định 10 của {@code application.yml} (biến {@code MEP_DB_POOL_SIZE}) không đọc được ở đây, nên
 * {@code DbSessionPropertiesTest} ghim mặc định đó ở tầng unit.
 */
@MepIntegrationTest
class ConnectionPoolIT {

    @Autowired
    DataSource dataSource;

    @Test
    void poolHasExplicitSizeAndFiveSecondConnectionTimeout() throws SQLException {
        HikariDataSource hikari = dataSource.unwrap(HikariDataSource.class);

        assertThat(hikari.getMaximumPoolSize()).isEqualTo(MepTestDatabaseConfiguration.TEST_POOL_SIZE);
        assertThat(hikari.getMinimumIdle()).isEqualTo(1);
        assertThat(hikari.getLeakDetectionThreshold()).isEqualTo(60_000L);
        assertThat(hikari.getConnectionTimeout()).isEqualTo(5_000L);
    }
}
