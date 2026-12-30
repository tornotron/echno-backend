package org.tornotron.echno_backend.clientremark.repository;

import java.util.Optional;
import java.util.UUID;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.tornotron.echno_backend.clientremark.ClientRemarkItemType;
import org.tornotron.echno_backend.clientremark.ClientRemarkStatus;
import org.tornotron.echno_backend.clientremark.domain.ClientRemark;

public interface ClientRemarkRepository
        extends JpaRepository<ClientRemark, UUID>, JpaSpecificationExecutor<ClientRemark> {

    Optional<ClientRemark> findByIdAndOrganization_Id(UUID id, Long organizationId);

    /** Resolving locks the row, so two people cannot both resolve it. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM ClientRemark r WHERE r.id = :id AND r.organization.id = :orgId")
    Optional<ClientRemark> lockByIdAndOrganizationId(@Param("id") UUID id, @Param("orgId") Long orgId);

    /** The oldest remark of this status on the item, which is the one the gate names. */
    Optional<ClientRemark> findFirstByOrganization_IdAndEntityTypeAndEntityIdAndStatusOrderByCreatedAtAscIdAsc(
            Long organizationId, ClientRemarkItemType entityType, String entityId, ClientRemarkStatus status);

    static Specification<ClientRemark> inOrganization(Long organizationId) {
        return (root, query, cb) -> cb.equal(root.get("organization").get("id"), organizationId);
    }
}
