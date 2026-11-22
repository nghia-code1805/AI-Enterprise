package vn.mep.testsupport.sample;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Repository của {@link SampleDocument}; chỉ dùng trong test. */
public interface SampleDocumentRepository extends JpaRepository<SampleDocument, UUID> {

    /** Chứng từ có mã bắt đầu bằng {@code prefix}; danh sách dòng chưa nạp (nạp lười). */
    List<SampleDocument> findByCodeStartingWith(String prefix);

    /** Như {@link #findByCodeStartingWith} nhưng nạp luôn danh sách dòng bằng một câu SELECT (join fetch). */
    @Query("select distinct d from SampleDocument d left join fetch d.lines where d.code like concat(:prefix, '%')")
    List<SampleDocument> findWithLinesByCodePrefix(@Param("prefix") String prefix);
}
