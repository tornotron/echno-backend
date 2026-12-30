package org.tornotron.echno_backend.clientremark.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Filter;
import org.tornotron.echno_backend.clientremark.ClientRemarkItemType;
import org.tornotron.echno_backend.clientremark.ClientRemarkStatus;
import org.tornotron.echno_backend.common.multitenancy.TenantScopedEntity;
import org.tornotron.echno_backend.organization.Organization;

/**
 * A remark a client or owner left on an item they can see, and what became of it.
 *
 * <p>The item is named by type and id, the way a payment reversal names its payment, so the record
 * does not depend on any one module. The id is text because tasks are numbered and inspections and
 * bills are UUIDs. The project is copied from the item when the remark is made, so the lists narrow
 * to the projects a reader reaches without a join per row. People are employee ids.
 */
@Entity
@Table(name = "client_remark")
@Filter(name = "orgFilter", condition = "organization_id = :organizationId")
@Getter
@Setter
@NoArgsConstructor
public class ClientRemark implements TenantScopedEntity {

    public static final int BODY_MAX = 2000;
    public static final int NOTE_MAX = 2000;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "organization_id", nullable = false)
    private Organization organization;

    @Column(name = "project_id", nullable = false)
    private Long projectId;

    @Enumerated(EnumType.STRING)
    @Column(name = "entity_type", nullable = false, length = 30)
    private ClientRemarkItemType entityType;

    @Column(name = "entity_id", nullable = false, length = 64)
    private String entityId;

    /** The item's name as a person reads it, copied when the remark is made. */
    @Column(name = "entity_label", nullable = false, length = 300)
    private String entityLabel;

    @Column(name = "author_id", nullable = false)
    private Long authorId;

    @Column(name = "body", nullable = false, length = BODY_MAX)
    private String body;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ClientRemarkStatus status = ClientRemarkStatus.OPEN;

    /** The person responsible for the item when the remark was made; null when nobody could be named. */
    @Column(name = "routed_to")
    private Long routedTo;

    @Column(name = "resolution_note", length = NOTE_MAX)
    private String resolutionNote;

    @Column(name = "resolved_by")
    private Long resolvedBy;

    @Column(name = "resolved_at")
    private LocalDateTime resolvedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
}
