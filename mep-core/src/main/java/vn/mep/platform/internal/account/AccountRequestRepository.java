package vn.mep.platform.internal.account;

import java.util.Collection;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Yêu cầu tài khoản của tenant hiện tại. Gọi trong transaction của service (phương thức khai báo thêm không tự mở transaction). */
public interface AccountRequestRepository extends JpaRepository<AccountRequest, UUID> {

    Page<AccountRequest> findByStatus(AccountRequestStatus status, Pageable pageable);

    long countByStatusIn(Collection<AccountRequestStatus> statuses);

    /** Có yêu cầu tạo đang mở cho tên đăng nhập này không (không phân biệt hoa thường, như Keycloak). */
    @Query("""
            select count(r) > 0 from AccountRequest r
            where r.requestType = vn.mep.platform.internal.account.AccountRequestType.CREATE_USER
              and lower(r.username) = lower(:username)
              and r.status in (vn.mep.platform.internal.account.AccountRequestStatus.PENDING,
                               vn.mep.platform.internal.account.AccountRequestStatus.CLAIMED)
            """)
    boolean existsOpenCreate(@Param("username") String username);

    /** Có yêu cầu khóa đang mở cho người dùng này không. */
    @Query("""
            select count(r) > 0 from AccountRequest r
            where r.requestType = vn.mep.platform.internal.account.AccountRequestType.DISABLE_USER
              and r.userId = :userId
              and r.status in (vn.mep.platform.internal.account.AccountRequestStatus.PENDING,
                               vn.mep.platform.internal.account.AccountRequestStatus.CLAIMED)
            """)
    boolean existsOpenDisable(@Param("userId") UUID userId);
}
