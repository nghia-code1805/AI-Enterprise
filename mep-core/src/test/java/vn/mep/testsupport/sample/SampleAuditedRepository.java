package vn.mep.testsupport.sample;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Repository của {@link SampleAudited}; chỉ dùng trong test. */
public interface SampleAuditedRepository extends JpaRepository<SampleAudited, UUID> {}
