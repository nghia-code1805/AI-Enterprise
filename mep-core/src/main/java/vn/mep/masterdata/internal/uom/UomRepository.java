package vn.mep.masterdata.internal.uom;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Đơn vị tính của tenant hiện tại. Gọi trong transaction của service. */
public interface UomRepository extends JpaRepository<Uom, UUID> {

    boolean existsByCodeIgnoreCase(String code);
}
