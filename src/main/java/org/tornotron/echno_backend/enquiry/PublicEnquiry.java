package org.tornotron.echno_backend.enquiry;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/**
 * One submission of a public form, kept so that it survives a stack with no mail sender or a failed
 * send. {@code deliveredAt} stays null until the mail sender has taken it.
 *
 * <p>Global by nature: the visitor belongs to no organization. It is therefore not a
 * {@code TenantScopedEntity}, and nothing reads it back over the API.
 */
@Entity
@Getter
@Setter
@Table(name = "public_enquiry")
public class PublicEnquiry {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private EnquiryType type;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(nullable = false, length = 254)
    private String email;

    @Column(length = 200)
    private String company;

    @Column(length = 100)
    private String subject;

    @Column(name = "team_size", length = 20)
    private String teamSize;

    @Column(length = 5000)
    private String message;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "delivered_at")
    private Instant deliveredAt;
}
