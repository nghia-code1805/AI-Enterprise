package vn.mep.masterdata.internal.item;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Mặt hàng của tenant hiện tại. Gọi trong transaction của service. */
public interface ItemRepository extends JpaRepository<Item, UUID>, JpaSpecificationExecutor<Item> {

    boolean existsByCodeIgnoreCase(String code);

    Optional<Item> findByCodeIgnoreCase(String code);

    /** Các mặt hàng có mã, viết thường, nằm trong {@code codes}. */
    @Query("select i from Item i where lower(i.code) in :codes order by i.code")
    List<Item> findByLowerCodeIn(Collection<String> codes);

    /** Nạp và giữ khóa chia sẻ (FOR SHARE): mặt hàng không bị ngừng dùng khi quy đổi đang được thêm vào. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select i from Item i where i.id = :id")
    Optional<Item> findForShare(UUID id);

    /** Nạp và khóa dòng (FOR UPDATE) để việc ngừng dùng xếp hàng với việc thêm quy đổi. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Item i where i.id = :id")
    Optional<Item> findForUpdate(UUID id);
}
