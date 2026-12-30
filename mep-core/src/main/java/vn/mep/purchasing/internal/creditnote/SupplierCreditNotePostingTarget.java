package vn.mep.purchasing.internal.creditnote;

import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.DocumentPostingTarget;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.purchasing.events.SupplierCreditNoteRecorded;

/** Cổng "Đã ghi sổ" của chứng từ giảm công nợ (ADR 0033): bộ hạch toán gọi trong transaction ghi PUR-CN hoặc PUR-CN-REV. */
@Component
class SupplierCreditNotePostingTarget implements DocumentPostingTarget {

    private final SupplierCreditNoteRepository notes;
    private final DocumentLifecycle lifecycle;
    private final PlatformApi platform;

    SupplierCreditNotePostingTarget(
            SupplierCreditNoteRepository notes, DocumentLifecycle lifecycle, PlatformApi platform) {
        this.notes = notes;
        this.lifecycle = lifecycle;
        this.platform = platform;
    }

    @Override
    public String documentType() {
        return SupplierCreditNoteRecorded.DOCUMENT_TYPE;
    }

    @Override
    @Transactional
    public void markPosted(UUID documentId) {
        SupplierCreditNote note = notes.findForUpdate(documentId)
                .orElseThrow(() ->
                        new IllegalStateException("Không có chứng từ giảm công nợ " + documentId + " để đặt POSTED."));
        if (note.getStatus() == DocumentStatus.POSTED) {
            return;
        }
        note.sortedLines();
        lifecycle.markPosted(note);
        notes.saveAndFlush(note);
        platform.notifyChange(SupplierCreditNoteService.TOPIC, documentId);
    }
}
