package org.tornotron.echno_backend.organization;


import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.tornotron.echno_backend.common.documentnumber.DocumentNumberPrefix;
import org.tornotron.echno_backend.common.entity.Attachment;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.project.Project;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Represents an organization entity in the system.
 * This class is mapped to the "Organization" table in the database.
 */
@Entity
@Data
@NoArgsConstructor
@Table(name = "Organization",indexes = {
        @Index(name = "idx_organization_name", columnList = "organization_name")
})
public class Organization {

    /** The unique identifier for the organization. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id",nullable = false)
    private Long id;

    /** The name of the organization. It must be unique. */
    @Column(name = "organization_name", nullable = false)
    private String organizationName;

    /** The physical address of the organization. */
    @Column(name = "organization_address", nullable = false)
    private String organizationAddress;

    /** The contact email of the organization. */
    @Column(name = "organization_email",nullable = false)
    private String organizationEmail;

    /** The contact phone number of the organization. */
    @Column(name = "organization_phone", nullable = false)
    private String organizationPhone;

    /** The official website of the organization. */
    @Column(name = "organization_website", nullable = true)
    private String organizationWebsite;

    /** The URL or path to the organization's logo. */
    @Column(name = "organization_logo", nullable = true)
    private String organizationLogo;

    /** The timestamp when the organization was created. */
    @Column(name = "created_at", nullable = true)
    private LocalDateTime createdAt;

    /** The list of projects associated with this organization. */
    @OneToMany(mappedBy = "organization")
    private List<Project> projects;

    /** The list of employees belonging to this organization. */
    @OneToMany(mappedBy = "organization")
    private List<Employee> employees;

    /** The ID of the user who created this organization record. */
    @Column(name = "creator_id", nullable = true)
    private Integer creatorId;

    /** A flag indicating whether the organization is active. */
    @Column(name = "is_active", nullable = true)
    private Boolean isActive;

    /**
     * Whether this organization has consented, in writing, to its inspection evidence being
     * exported into the construction image dataset. Off by default; the flag records the
     * client's written line and nothing exports without it. Toggled only by the organization's
     * system-admin through the dataset-consent endpoint.
     */
    @Column(name = "dataset_consent", nullable = false)
    private boolean datasetConsent = false;

    /**
     * The prefix that opens every document number the organization issues from now on, for
     * example {@code SCH} in {@code SCH-PO-0042/2027}: 2 to 5 uppercase letters or digits. Given a
     * default from the name when the organization is created, and changed only by its org admin
     * through the document-numbering endpoint. Null only on an organization created before
     * prefixes existed and not yet reached by {@link DocumentNumberPrefixBackfill}.
     */
    @Column(name = "document_number_prefix", length = 5)
    private String documentNumberPrefix;

    /**
     * Whether the document date's month goes between the sequence and the year
     * ({@code SCH-PO-0042/03/2027}). Off by default. GST invoice numbers never carry it.
     */
    @Column(name = "document_number_include_month", nullable = false)
    private boolean documentNumberIncludeMonth = false;

    /** The list of attachments associated with this organization. */
    @OneToMany(mappedBy = "organization")
    private List<Attachment> attachments;

    /**
     * Gives a new organization the default document number prefix its name suggests, when the
     * creating code has not chosen one. {@link OrganizationProvisioning} chooses one that avoids
     * prefixes already in use; this catches every other path that persists an organization.
     */
    @PrePersist
    void defaultDocumentNumberPrefix() {
        if (documentNumberPrefix == null) {
            documentNumberPrefix = DocumentNumberPrefix.deriveFrom(organizationName);
        }
    }

    public void addAttachment(Attachment attachment) {
        attachments.add(attachment);
        attachment.setOrganization(
                this
        );

    }
}