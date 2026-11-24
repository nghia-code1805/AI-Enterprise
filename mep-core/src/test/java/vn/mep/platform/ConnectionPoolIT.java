package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.mep.testsupport.MepIntegrationTest;

/**
 * Pool kết nối khai tường minh ở {@code application.yml} (ADR 0014): mỗi {@code POST} của người dùng giữ một kết nối
 * suốt request nên kích thước pool và thời gian chờ kết nối là hành vi cần ghim, không để rơi về mặc định của Hikari
 * (chờ 30 giây rồi 500). Chờ quá {@code connection-timeout} thì {@code ApiProblems} đổi lỗi thành 503
 * {@code MEP-API-BUSY}. {@code connection-timeout} của Hikari là số mili giây: dạng "5s" làm context không khởi động
 * được, nên test này cũng giữ cho khóa không bị đổi sang dạng thời lượng.
 */
@MepIntegrationTest
class ConnectionPoolIT {

    @Autowired
    DataSource dataSource;

    @Test
    void poolHasExplicitSizeAndFiveSecondConnectionTimeout() throws SQLException {
        HikariDataSource hikari = dataSource.unwrap(HikariDataSource.class);

        assertThat(hikari.getMaximumPoolSize()).isEqualTo(10);
        assertThat(hikari.getConnectionTimeout()).isEqualTo(5_000L);
    }
}
