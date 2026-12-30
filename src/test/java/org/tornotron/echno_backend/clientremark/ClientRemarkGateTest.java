package org.tornotron.echno_backend.clientremark;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.tornotron.echno_backend.clientremark.domain.ClientRemark;
import org.tornotron.echno_backend.clientremark.repository.ClientRemarkRepository;
import org.tornotron.echno_backend.clientremark.service.ClientRemarkGate;
import org.tornotron.echno_backend.clientremark.service.ClientRemarkOpenException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.organization.OrganizationRepository;

/** The one check every staff write on a task, inspection or bill asks. */
@ExtendWith(MockitoExtension.class)
class ClientRemarkGateTest {

    private static final Long ORG = 100L;

    @Mock private ClientRemarkRepository remarks;
    @Mock private OrganizationRepository organizations;
    @Mock private EmployeeRepository employees;

    private ClientRemarkGate gate;

    @BeforeEach
    void setUp() {
        TenantContext.setCurrentOrgId(ORG);
        gate = new ClientRemarkGate(remarks, organizations, employees);
        lenient().when(employees.findNamesByIds(any(), any())).thenReturn(List.of());
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void anItemWithNoOpenRemarkPassesWithoutReadingTheSetting() {
        when(remarks.findFirstByOrganization_IdAndEntityTypeAndEntityIdAndStatusOrderByCreatedAtAscIdAsc(
                ORG, ClientRemarkItemType.TASK, "42", ClientRemarkStatus.OPEN)).thenReturn(Optional.empty());

        assertThatCode(() -> gate.requireNoOpenRemark(ClientRemarkItemType.TASK, 42L)).doesNotThrowAnyException();
        verify(organizations, never()).findClientRemarksBlockChanges(any());
    }

    @Test
    void anOpenRemarkRefusesTheWriteAndNamesTheRemark() {
        ClientRemark open = open("The slab looks low on grid C");
        when(remarks.findFirstByOrganization_IdAndEntityTypeAndEntityIdAndStatusOrderByCreatedAtAscIdAsc(
                ORG, ClientRemarkItemType.TASK, "42", ClientRemarkStatus.OPEN)).thenReturn(Optional.of(open));
        when(organizations.findClientRemarksBlockChanges(ORG)).thenReturn(Optional.of(true));

        assertThatExceptionOfType(ClientRemarkOpenException.class)
                .isThrownBy(() -> gate.requireNoOpenRemark(ClientRemarkItemType.TASK, 42L))
                .withMessageContaining("open client remark")
                .withMessageContaining("The slab looks low on grid C")
                .withMessageContaining(open.getId().toString())
                .satisfies(e -> {
                    org.assertj.core.api.Assertions.assertThat(e.getRemarkId()).isEqualTo(open.getId());
                    org.assertj.core.api.Assertions.assertThat(e.getItemType()).isEqualTo(ClientRemarkItemType.TASK);
                });
    }

    @Test
    void theSettingOffLetsTheWriteThrough() {
        when(remarks.findFirstByOrganization_IdAndEntityTypeAndEntityIdAndStatusOrderByCreatedAtAscIdAsc(
                ORG, ClientRemarkItemType.BILL, "b", ClientRemarkStatus.OPEN)).thenReturn(Optional.of(open("x")));
        when(organizations.findClientRemarksBlockChanges(ORG)).thenReturn(Optional.of(false));

        assertThatCode(() -> gate.requireNoOpenRemark(ClientRemarkItemType.BILL, "b")).doesNotThrowAnyException();
    }

    @Test
    void noTenantOrNoIdPasses() {
        assertThatCode(() -> gate.requireNoOpenRemark(ClientRemarkItemType.TASK, null)).doesNotThrowAnyException();
        TenantContext.clear();
        assertThatCode(() -> gate.requireNoOpenRemark(ClientRemarkItemType.TASK, 1L)).doesNotThrowAnyException();
        verify(remarks, never()).findFirstByOrganization_IdAndEntityTypeAndEntityIdAndStatusOrderByCreatedAtAscIdAsc(
                any(), any(), any(), any());
    }

    private static ClientRemark open(String body) {
        ClientRemark remark = new ClientRemark();
        remark.setId(UUID.randomUUID());
        remark.setEntityType(ClientRemarkItemType.TASK);
        remark.setEntityId("42");
        remark.setAuthorId(31L);
        remark.setBody(body);
        remark.setStatus(ClientRemarkStatus.OPEN);
        remark.setCreatedAt(LocalDateTime.now());
        return remark;
    }
}
