package vn.mep.accounting.internal.gl;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Đọc sổ cái của tenant hiện tại (chỉ đọc: không có {@code save}/{@code delete}). Gọi trong transaction của service. */
public interface JournalEntryRepository extends Repository<JournalEntry, UUID> {

    Optional<JournalEntry> findById(UUID id);

    Page<JournalEntry> findAll(Specification<JournalEntry> filter, Pageable pageable);

    /** Bút toán của một chứng từ, theo thứ tự ghi sổ. */
    List<JournalEntry> findBySourceDocTypeAndSourceDocIdOrderByCreatedAtAscIdAsc(
            String sourceDocType, UUID sourceDocId);

    /** Dòng của một bút toán theo số dòng. */
    @Query("select l from JournalLine l where l.journalEntryId = :entryId order by l.lineNo")
    List<JournalLine> linesOf(@Param("entryId") UUID entryId);

    /** Dòng của nhiều bút toán, theo bút toán rồi số dòng. */
    @Query("select l from JournalLine l where l.journalEntryId in :entryIds order by l.journalEntryId, l.lineNo")
    List<JournalLine> linesOf(@Param("entryIds") Collection<UUID> entryIds);
}
