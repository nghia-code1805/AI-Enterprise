package vn.mep.platform.internal.persistence;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityTransaction;
import java.time.Duration;
import org.hibernate.FlushMode;
import org.hibernate.HibernateException;
import org.hibernate.Session;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.jdbc.Work;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.DefaultTransactionDefinition;

/**
 * Lỗi khi đặt biến phiên không được bị nuốt: transaction không có {@code app.tenant_id} thì RLS không cách ly được,
 * nên {@code beginTransaction} phải ném lỗi ra để {@code JpaTransactionManager} hủy transaction. Dùng mock vì không
 * thể bắt PostgreSQL thật lỗi đúng ở câu {@code set_config}.
 */
class TenantSessionJpaDialectTest {

    private static final DbSessionProperties PROPERTIES =
            new DbSessionProperties(Duration.ofSeconds(5), Duration.ofSeconds(30), Duration.ofMinutes(1));

    @Test
    void setConfigFailureIsNotSwallowed() {
        HibernateException failure = new HibernateException("set_config thất bại");
        SessionImplementor session = mock(SessionImplementor.class);
        when(session.getHibernateFlushMode()).thenReturn(FlushMode.AUTO);
        doThrow(failure).when(session).doWork(any(Work.class));
        EntityManager entityManager = mock(EntityManager.class);
        when(entityManager.getTransaction()).thenReturn(mock(EntityTransaction.class));
        when(entityManager.unwrap(SessionImplementor.class)).thenReturn(session);
        when(entityManager.unwrap(Session.class)).thenReturn(session);
        TenantSessionJpaDialect dialect = new TenantSessionJpaDialect(PROPERTIES);

        assertThatThrownBy(() -> dialect.beginTransaction(entityManager, new DefaultTransactionDefinition()))
                .isSameAs(failure);
        verify(session).doWork(any(Work.class));
    }
}
