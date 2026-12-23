package vn.mep.accounting.internal.posting;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface PostingEventRepository extends JpaRepository<PostingEvent, UUID> {

    Optional<PostingEvent> findByEventId(UUID eventId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from PostingEvent e where e.id = :id")
    Optional<PostingEvent> findForUpdate(@Param("id") UUID id);

    Page<PostingEvent> findByStatus(PostingEventStatus status, Pageable pageable);

    Page<PostingEvent> findByEventCode(String eventCode, Pageable pageable);

    Page<PostingEvent> findByStatusAndEventCode(PostingEventStatus status, String eventCode, Pageable pageable);

    /** Sự kiện lỗi có ngày chứng từ trong {@code [from, to]}, cộng sự kiện lỗi chưa đọc được ngày. */
    @Query("""
            select count(e) from PostingEvent e
            where e.status = vn.mep.accounting.internal.posting.PostingEventStatus.ERROR
              and (e.docDate is null or e.docDate between :from and :to)
            """)
    long countErrorsBetween(@Param("from") LocalDate from, @Param("to") LocalDate to);

    /** Sự kiện ở {@code status} của các mã đã cho, ngày chứng từ không sau {@code asOf} hoặc chưa đọc được ngày. */
    @Query("""
            select count(e) from PostingEvent e
            where e.status = :status and e.eventCode in :codes and (e.docDate is null or e.docDate <= :asOf)
            """)
    long countOf(
            @Param("status") PostingEventStatus status,
            @Param("codes") Collection<String> codes,
            @Param("asOf") LocalDate asOf);
}
