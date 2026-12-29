package org.tornotron.echno_backend.subcontract;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.subcontract.dto.ContractMilestoneDto;
import org.tornotron.echno_backend.subcontract.dto.SubContractCreationDto;
import org.tornotron.echno_backend.subcontract.dto.SubContractDto;
import org.tornotron.echno_backend.subcontract.mapper.SubContractMapperImpl;
import org.tornotron.echno_backend.wbs.WbsElement;
import org.tornotron.echno_backend.wbs.WbsElementRepository;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A payment milestone may point at its schedule milestone, a WBS element, only on the contract's own
 * project: the same rule a BOQ item's activity is held to (work progress inspection, step 2).
 */
@ExtendWith(MockitoExtension.class)
class ContractMilestoneScheduleLinkTest {

    private static final long ORG = 7L;
    private static final long PROJECT = 40L;

    @Mock private SubContractRepository subContractRepository;
    @Mock private TenantEntityHelper tenantEntityHelper;
    @Mock private ObjectProvider<SubContractRecords> contractRecords;
    @Mock private WbsElementRepository wbsElements;

    private SubContractService service;

    @BeforeEach
    void setUp() {
        service = new SubContractService(subContractRepository, new SubContractMapperImpl(), tenantEntityHelper,
                contractRecords, wbsElements);
        Organization organization = new Organization();
        organization.setId(ORG);
        lenient().when(tenantEntityHelper.resolveCurrentOrganization()).thenReturn(organization);
        lenient().when(subContractRepository.saveAndFlush(any(SubContract.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    private static WbsElement element(long id, long projectId) {
        Project project = new Project();
        project.setId(projectId);
        WbsElement element = new WbsElement();
        element.setId(id);
        element.setWbsCode("1.4.1");
        element.setProject(project);
        element.setIsMilestone(true);
        return element;
    }

    private static SubContractCreationDto contract(Long projectId, Long wbsElementId) {
        ContractMilestoneDto milestone = new ContractMilestoneDto(
                null,
                "Design freeze",
                null,
                null,
                null,
                null,
                null,
                null,
                wbsElementId);
        SubContractCreationDto dto = new SubContractCreationDto(
                null,
                "Design services",
                null,
                null,
                "Studio Arc",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                projectId,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                List.of(milestone));
        return dto;
    }

    @Test
    void aMilestoneOnTheContractsProjectIsLinked() {
        when(wbsElements.findByIdAndOrganization_Id(118L, ORG)).thenReturn(Optional.of(element(118L, PROJECT)));

        SubContractDto created = service.create(contract(PROJECT, 118L));

        assertThat(created.milestones()).singleElement()
                .extracting(ContractMilestoneDto::wbsElementId).isEqualTo(118L);
    }

    @Test
    void anElementOfAnotherProjectIsRefused() {
        when(wbsElements.findByIdAndOrganization_Id(118L, ORG)).thenReturn(Optional.of(element(118L, 99L)));

        assertThatThrownBy(() -> service.create(contract(PROJECT, 118L)))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("not part of this contract's project");
        verify(subContractRepository, never()).saveAndFlush(any());
    }

    @Test
    void aContractWithNoProjectLinksNothing() {
        when(wbsElements.findByIdAndOrganization_Id(118L, ORG)).thenReturn(Optional.of(element(118L, PROJECT)));

        assertThatThrownBy(() -> service.create(contract(null, 118L)))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void anElementOutsideTheOrganizationIsNotFound() {
        when(wbsElements.findByIdAndOrganization_Id(118L, ORG)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(contract(PROJECT, 118L)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void noLinkNeedsNoLookup() {
        SubContractDto created = service.create(contract(PROJECT, null));

        assertThat(created.milestones()).singleElement()
                .extracting(ContractMilestoneDto::wbsElementId).isNull();
        verify(wbsElements, never()).findByIdAndOrganization_Id(any(), any());
    }

    @Test
    void theIngestionPortAcceptsTheLink() {
        SubContract existing = new SubContract();
        Organization organization = new Organization();
        organization.setId(ORG);
        existing.setOrganization(organization);
        existing.setProjectId(PROJECT);
        when(subContractRepository.findByIdAndOrganization_Id(5L, ORG)).thenReturn(Optional.of(existing));
        when(wbsElements.findByIdAndOrganization_Id(118L, ORG)).thenReturn(Optional.of(element(118L, PROJECT)));
        ContractMilestoneDto dto = new ContractMilestoneDto(
                null,
                "Foundation",
                null,
                null,
                null,
                null,
                null,
                null,
                118L);

        service.addMilestone(5L, dto);

        assertThat(existing.getMilestones()).singleElement()
                .extracting(ContractMilestone::getWbsElementId).isEqualTo(118L);
    }
}
