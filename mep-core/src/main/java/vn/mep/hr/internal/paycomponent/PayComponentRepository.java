package vn.mep.hr.internal.paycomponent;

import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Khoản lương tự khai của tenant hiện tại. Gọi trong transaction của service. */
interface PayComponentRepository extends JpaRepository<PayComponent, UUID> {

    Optional<PayComponent> findByCode(String code);

    @Query("""
            select c from PayComponent c
            where (:kind is null or c.kind = :kind) and (:appliesTo is null or c.appliesTo = :appliesTo)
            """)
    Page<PayComponent> search(
            @Param("kind") @Nullable PayComponentKind kind,
            @Param("appliesTo") @Nullable PayAppliesTo appliesTo,
            Pageable pageable);

    /** Khoản có nằm trên hợp đồng nào không, kể cả hợp đồng nháp. */
    @Query(nativeQuery = true, value = """
            select exists (select 1 from hr.contract_component where component_id = :id)
            """)
    boolean usedByContract(@Param("id") UUID id);
}
