package vn.mep.platform.internal.print;

import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.DocumentHistoryEntry;
import vn.mep.platform.DocumentHistoryEntry.Action;
import vn.mep.platform.DocumentLifecycle;
import vn.mep.platform.DocumentPrinter;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentStatus;
import vn.mep.platform.kernel.EntityLabel;
import vn.mep.platform.kernel.LabelDirectory;
import vn.mep.platform.kernel.PrintedDocument;
import vn.mep.platform.kernel.PrintedFile;

@Component
class DefaultDocumentPrinter implements DocumentPrinter {

    private static final String DRAFT = "BẢN NHÁP, CHƯA CÓ HIỆU LỰC";
    private static final String UNKNOWN = "(không rõ)";

    private final DocumentLifecycle lifecycle;
    private final LabelDirectory labels;
    private final DateTimeFormatter moment;

    DefaultDocumentPrinter(DocumentLifecycle lifecycle, LabelDirectory labels, Clock clock) {
        this.lifecycle = lifecycle;
        this.labels = labels;
        this.moment = DateTimeFormatter.ofPattern("HH:mm 'ngày' dd/MM/yyyy").withZone(clock.getZone());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public PrintedFile print(DocumentEntity document, PrintedDocument content) {
        boolean effective =
                document.getStatus() == DocumentStatus.APPROVED || document.getStatus() == DocumentStatus.POSTED;
        String docNo = document.getDocNo();
        byte[] pdf = PrintedDocumentPdf.write(
                content,
                docNo,
                document.getDocDate(),
                effective ? null : DRAFT,
                effective ? trail(document) : List.of());
        return new PrintedFile((docNo == null ? document.numberPrefix() + "-nhap" : docNo) + ".pdf", pdf);
    }

    /** Người lập và người duyệt ở lượt trình cuối; người duyệt của lượt đã bị trả về thì không in. */
    private List<String> trail(DocumentEntity document) {
        List<DocumentHistoryEntry> approvals = new ArrayList<>();
        for (DocumentHistoryEntry entry : lifecycle.history(document)) {
            if (entry.action() == Action.SUBMIT) {
                approvals.clear();
            } else if (entry.action() == Action.APPROVE) {
                approvals.add(entry);
            }
        }
        UUID author = Objects.requireNonNull(document.getCreatedBy(), "createdBy");
        Set<UUID> people = new HashSet<>();
        people.add(author);
        approvals.forEach(entry -> people.add(entry.actorId()));
        Map<UUID, EntityLabel> names = labels.labels("USER", people);
        List<String> lines = new ArrayList<>();
        lines.add(line("Lập", names, author, Objects.requireNonNull(document.getCreatedAt(), "createdAt")));
        approvals.forEach(entry -> lines.add(line("Duyệt", names, entry.actorId(), entry.occurredAt())));
        return lines;
    }

    private String line(String what, Map<UUID, EntityLabel> names, UUID person, Instant at) {
        EntityLabel name = names.get(person);
        return what + " trên hệ thống: " + (name == null ? UNKNOWN : name.name()) + ", " + moment.format(at);
    }
}
