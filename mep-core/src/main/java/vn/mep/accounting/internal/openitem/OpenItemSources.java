package vn.mep.accounting.internal.openitem;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Tra chứng từ gốc của các khoản mở. Không kiểm quyền: người gọi đã kiểm quyền đọc chứng từ, lần khớp chứa các khoản đó. */
@Component
public class OpenItemSources {

    private final OpenItemRepository items;

    OpenItemSources(OpenItemRepository items) {
        this.items = items;
    }

    @Transactional(readOnly = true)
    public Map<UUID, OpenItemSourceView> of(Collection<UUID> openItemIds) {
        return items.findAllById(Set.copyOf(openItemIds)).stream()
                .collect(Collectors.toMap(
                        OpenItem::getId,
                        item -> new OpenItemSourceView(
                                item.getSourceDocType(),
                                item.getSourceDocId(),
                                item.getSourceDocNo(),
                                item.getDocDate(),
                                item.getDueDate(),
                                item.getSide())));
    }
}
