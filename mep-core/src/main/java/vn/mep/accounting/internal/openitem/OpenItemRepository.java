package vn.mep.accounting.internal.openitem;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

interface OpenItemRepository extends JpaRepository<OpenItem, UUID>, JpaSpecificationExecutor<OpenItem> {}
