package vn.mep.testsupport.sample;

import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Repository của {@link SampleDocument}; chỉ dùng trong test. */
public interface SampleDocumentRepository extends JpaRepository<SampleDocument, UUID> {

    /** Chứng từ có mã bắt đầu bằng {@code prefix}; danh sách dòng chưa nạp (nạp lười). */
    List<SampleDocument> findByCodeStartingWith(String prefix);

    /** Một trang chứng từ có mã bắt đầu bằng {@code prefix} (phân trang offset, kèm tổng số dòng). */
    Page<SampleDocument> findByCodeStartingWith(String prefix, Pageable pageable);

    /** Trang đầu của phân trang keyset: {@code limit} dòng đầu theo {@code id} tăng dần. */
    List<SampleDocument> findByCodeStartingWithOrderByIdAsc(String prefix, Limit limit);

    /**
     * Các trang sau của phân trang keyset: {@code limit} dòng có {@code id} lớn hơn {@code after}. So sánh {@code uuid}
     * do PostgreSQL làm (byte không dấu), khớp thứ tự UUID v7 theo thời gian.
     */
    List<SampleDocument> findByCodeStartingWithAndIdGreaterThanOrderByIdAsc(String prefix, UUID after, Limit limit);

    /** Như {@link #findByCodeStartingWith(String)} nhưng nạp luôn danh sách dòng bằng một câu SELECT (join fetch). */
    @Query("select distinct d from SampleDocument d left join fetch d.lines where d.code like concat(:prefix, '%')")
    List<SampleDocument> findWithLinesByCodePrefix(@Param("prefix") String prefix);
}
