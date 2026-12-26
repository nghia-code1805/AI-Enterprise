package vn.mep.accounting.internal.openitem;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.finance.ManualClearings;

/** Cài cổng {@link ManualClearings} của {@code finance} (ADR 0067) từ {@code acc.clearing}. */
@Component
class OpenItemManualClearings implements ManualClearings {

    private final JdbcClient jdbc;

    OpenItemManualClearings(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<UUID> activeOf(String documentType, UUID documentId) {
        return jdbc.sql(OpenItemBook.MANUAL_CLEARINGS
                        + " and i.source_doc_type = :type and i.source_doc_id = :id order by c.id")
                .param("type", documentType)
                .param("id", documentId)
                .query(UUID.class)
                .list();
    }
}
