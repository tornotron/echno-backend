package org.tornotron.echno_backend.organization;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.common.documentnumber.DocumentNumberAllocator;
import org.tornotron.echno_backend.common.documentnumber.DocumentNumberFormat;
import org.tornotron.echno_backend.common.documentnumber.DocumentNumberPrefix;
import org.tornotron.echno_backend.common.documentnumber.DocumentNumberType;
import org.tornotron.echno_backend.common.documentnumber.NumberingScheme;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.time.SiteClock;
import org.tornotron.echno_backend.organization.dto.DocumentNumberingDto;

import java.time.Clock;
import java.time.LocalDate;

/**
 * Reads and sets an organization's document numbering: its prefix and whether numbers carry the
 * month. A change applies to documents numbered after it; numbers already issued keep their shape.
 *
 * <p>Kept apart from the free-map organization update, which hr-admin may use: the prefix goes on
 * the organization's invoices, so only its org admin sets it, through the endpoint that guards it.
 */
@Slf4j
@Service
public class DocumentNumberingSettingsService {

    private static final long EXAMPLE_SEQUENCE = 42;
    private static final long EXAMPLE_INVOICE_SEQUENCE = 123;

    private final OrganizationRepository repository;
    private final DocumentNumberAllocator allocator;
    private final Clock siteClock;

    public DocumentNumberingSettingsService(OrganizationRepository repository, DocumentNumberAllocator allocator,
                                            @SiteClock Clock siteClock) {
        this.repository = repository;
        this.allocator = allocator;
        this.siteClock = siteClock;
    }

    @Transactional(readOnly = true)
    public DocumentNumberingDto get(Long organizationId) {
        return toDto(find(organizationId));
    }

    /**
     * Sets the prefix and the month flag.
     *
     * @throws IllegalArgumentException if the prefix is not 2 to 5 uppercase letters or digits;
     *                                  the request body is validated first, so this is the guard
     *                                  for any other caller
     */
    @Transactional
    public DocumentNumberingDto update(Long organizationId, String prefix, boolean includeMonth) {
        if (!DocumentNumberPrefix.isValid(prefix)) {
            throw new IllegalArgumentException("A document number prefix is 2 to 5 uppercase letters or digits");
        }
        Organization organization = find(organizationId);
        String previous = effectivePrefix(organization);
        organization.setDocumentNumberPrefix(prefix);
        organization.setDocumentNumberIncludeMonth(includeMonth);
        Organization saved = repository.save(organization);
        log.info("Document numbering for organization {} set to prefix {} (was {}), month {}",
                organizationId, prefix, previous, includeMonth);
        return toDto(saved);
    }

    private Organization find(Long organizationId) {
        return repository.findById(organizationId).orElseThrow(() ->
                new ResourceNotFoundException("Organization with ID " + organizationId + " was not found"));
    }

    /**
     * The stored prefix, or for an organization not yet given one, the default the allocator will
     * store on its first number: the same derivation, so the screen shows what will be issued.
     */
    private String effectivePrefix(Organization organization) {
        return organization.getDocumentNumberPrefix() != null
                ? organization.getDocumentNumberPrefix()
                : allocator.defaultPrefixFor(organization.getOrganizationName());
    }

    private DocumentNumberingDto toDto(Organization organization) {
        NumberingScheme scheme = new NumberingScheme(
                effectivePrefix(organization), organization.isDocumentNumberIncludeMonth());
        LocalDate today = LocalDate.now(siteClock);
        return new DocumentNumberingDto(
                organization.getId(),
                scheme.prefix(),
                scheme.includeMonth(),
                DocumentNumberFormat.format(DocumentNumberType.PURCHASE_ORDER, scheme, EXAMPLE_SEQUENCE, today),
                DocumentNumberFormat.format(DocumentNumberType.INVOICE, scheme, EXAMPLE_INVOICE_SEQUENCE, today));
    }
}
