package org.tornotron.echno_backend.organization;

import org.tornotron.echno_backend.common.documentnumber.DocumentNumberAllocator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.organization.dto.DocumentNumberingDto;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DocumentNumberingSettingsServiceTest {

    private static final Clock MARCH_2027 = Clock.fixed(Instant.parse("2027-03-09T06:00:00Z"), ZoneId.of("Asia/Kolkata"));

    @Mock
    private OrganizationRepository repository;

    @Mock
    private DocumentNumberAllocator allocator;

    private DocumentNumberingSettingsService service() {
        return new DocumentNumberingSettingsService(repository, allocator, MARCH_2027);
    }

    private static Organization organization(String name, String prefix, boolean month) {
        Organization organization = new Organization();
        organization.setId(7L);
        organization.setOrganizationName(name);
        organization.setDocumentNumberPrefix(prefix);
        organization.setDocumentNumberIncludeMonth(month);
        return organization;
    }

    @Test
    void get_showsTheStoredSettingsWithExamples() {
        when(repository.findById(7L)).thenReturn(Optional.of(organization("Schreiner Interiors", "SCH", true)));

        DocumentNumberingDto dto = service().get(7L);

        assertThat(dto.prefix()).isEqualTo("SCH");
        assertThat(dto.includeMonth()).isTrue();
        assertThat(dto.exampleNumber()).isEqualTo("SCH-PO-0042/03/2027");
        assertThat(dto.exampleInvoiceNumber()).isEqualTo("SCH/0123/2027");
    }

    @Test
    void get_onAnOrganizationNotYetGivenAPrefix_showsTheDefaultFromItsName() {
        when(repository.findById(7L)).thenReturn(Optional.of(organization("Schreiner Interiors", null, false)));
        // The allocator's derivation, which avoids prefixes in use, is the one shown.
        when(allocator.defaultPrefixFor("Schreiner Interiors")).thenReturn("SIN");

        assertThat(service().get(7L).prefix()).isEqualTo("SIN");
    }

    @Test
    void update_storesThePrefixAndTheMonthFlag() {
        Organization organization = organization("Schreiner Interiors", "SCH", false);
        when(repository.findById(7L)).thenReturn(Optional.of(organization));
        when(repository.save(organization)).thenReturn(organization);

        DocumentNumberingDto dto = service().update(7L, "SI2", true);

        assertThat(organization.getDocumentNumberPrefix()).isEqualTo("SI2");
        assertThat(organization.isDocumentNumberIncludeMonth()).isTrue();
        assertThat(dto.exampleNumber()).isEqualTo("SI2-PO-0042/03/2027");
    }

    @Test
    void update_refusesAnInvalidPrefixBeforeTouchingTheOrganization() {
        assertThatThrownBy(() -> service().update(7L, "sch", false)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service().update(7L, "TOOLONG", false)).isInstanceOf(IllegalArgumentException.class);

        verify(repository, never()).save(any());
    }

    @Test
    void update_onAMissingOrganization_isNotFound() {
        when(repository.findById(7L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().update(7L, "SCH", false)).isInstanceOf(ResourceNotFoundException.class);
    }
}
