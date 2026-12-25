package vn.mep.finance.internal.bank;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Dòng sao kê của tenant hiện tại. Gọi trong transaction của service. */
public interface BankStatementLineRepository extends JpaRepository<BankStatementLine, UUID> {

    Page<BankStatementLine> findByStatementId(UUID statementId, Pageable pageable);

    Page<BankStatementLine> findByStatementIdAndMatchStatus(
            UUID statementId, BankMatchStatus matchStatus, Pageable pageable);

    Optional<BankStatementLine> findByIdAndStatementId(UUID id, UUID statementId);

    /** Nạp và khóa các dòng chưa xử lý của một sao kê, theo số dòng. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from BankStatementLine l where l.statementId = :statementId"
            + " and l.matchStatus = vn.mep.finance.internal.bank.BankMatchStatus.UNMATCHED order by l.lineNo")
    List<BankStatementLine> findUnmatchedForUpdate(@Param("statementId") UUID statementId);

    /** Nạp và khóa dòng ({@code FOR UPDATE}): khớp, bỏ qua và bỏ khớp xếp hàng ở đây. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from BankStatementLine l where l.id = :id and l.statementId = :statementId")
    Optional<BankStatementLine> findForUpdate(@Param("id") UUID id, @Param("statementId") UUID statementId);

    /** Số dòng theo trạng thái đối chiếu của một sao kê: mỗi phần tử là {@code [trạng thái, số dòng]}. */
    @Query("select l.matchStatus, count(l) from BankStatementLine l where l.statementId = :statementId"
            + " group by l.matchStatus")
    List<Object[]> countByStatus(@Param("statementId") UUID statementId);
}
