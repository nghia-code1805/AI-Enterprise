package vn.mep.masterdata.internal.item;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.TextSearch;

/** Tìm mặt hàng theo chữ trong một tập đã biết, cho danh sách của module khác (tồn kho). */
@Component
public class ItemSearch {

    private final ItemRepository items;

    ItemSearch(ItemRepository items) {
        this.items = items;
    }

    /** Id các mặt hàng trong {@code among} khớp {@code q}. */
    @Transactional(readOnly = true)
    public Set<UUID> matching(String q, Collection<UUID> among) {
        Specification<Item> matches = TextSearch.of(q).inFolded("searchText");
        if (among.isEmpty()) {
            return Set.of();
        }
        return items.findAll(matches.and((root, query, cb) -> root.get("id").in(among))).stream()
                .map(Item::requireId)
                .collect(Collectors.toSet());
    }
}
