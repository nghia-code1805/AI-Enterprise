package vn.mep.accounting.internal.gl;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Đọc sổ cái của tenant hiện tại (chỉ đọc: không có {@code save}/{@code delete}). Gọi trong transaction của service. */
public interface JournalEntryRepository extends Repository<JournalEntry, UUID> {

    Optional<JournalEntry> findById(UUID id);

    Page<JournalEntry> findByEntryDateBetween(LocalDate from, LocalDate to, Pageable pageable);

    Page<JournalEntry> findByEntryDateBetweenAndSourceType(
            LocalDate from, LocalDate to, LedgerSource sourceType, Pageable pageable);

    /** Dòng của một bút toán theo số dòng. */
    @Query("select l from JournalLine l where l.journalEntryId = :entryId order by l.lineNo")
    List<JournalLine> linesOf(@Param("entryId") UUID entryId);
}
