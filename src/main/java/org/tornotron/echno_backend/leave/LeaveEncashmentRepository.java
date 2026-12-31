package org.tornotron.echno_backend.leave;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.tornotron.echno_backend.leave.enums.EncashmentStatus;

import java.util.Optional;
import java.util.UUID;

public interface LeaveEncashmentRepository extends JpaRepository<LeaveEncashment, UUID> {

    Optional<LeaveEncashment> findByIdAndOrganizationId(UUID id, Long organizationId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM LeaveEncashment e WHERE e.id = :id AND e.organization.id = :organizationId")
    Optional<LeaveEncashment> lockByIdAndOrganizationId(@Param("id") UUID id,
                                                        @Param("organizationId") Long organizationId);

    boolean existsByEmployeeIdAndStatus(Long employeeId, EncashmentStatus status);

    @Query("SELECT e FROM LeaveEncashment e WHERE e.employee.id = :employeeId "
            + "AND e.organization.id = :organizationId ORDER BY e.requestedAt DESC, e.id DESC")
    Page<LeaveEncashment> findByEmployee(@Param("employeeId") Long employeeId,
                                         @Param("organizationId") Long organizationId, Pageable pageable);

    @Query("SELECT e FROM LeaveEncashment e WHERE e.organization.id = :organizationId "
            + "AND (:status IS NULL OR e.status = :status) ORDER BY e.requestedAt DESC, e.id DESC")
    Page<LeaveEncashment> findByOrganization(@Param("organizationId") Long organizationId,
                                             @Param("status") EncashmentStatus status, Pageable pageable);
}
