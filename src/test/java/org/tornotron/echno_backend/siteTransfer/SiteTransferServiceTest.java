package org.tornotron.echno_backend.siteTransfer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.tornotron.echno_backend.common.events.SiteTransferCreatedEvent;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.history.StatusTransitionRecorder;
import org.tornotron.echno_backend.common.history.StatusTransitionRepository;
import org.tornotron.echno_backend.common.history.mapper.StatusTransitionMapper;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.service.CurrentEmployeeService;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.inventoryTransaction.InventoryService;
import org.tornotron.echno_backend.material.Material;
import org.tornotron.echno_backend.material.MaterialRepository;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.project.ProjectRepository;
import org.tornotron.echno_backend.siteTransfer.dto.SiteTransferCreationDto;
import org.tornotron.echno_backend.siteTransfer.dto.SiteTransferItemDto;
import org.tornotron.echno_backend.common.documentnumber.DocumentNumberAllocator;
import org.tornotron.echno_backend.common.documentnumber.DocumentNumberType;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.siteTransfer.enums.SiteTransferStatus;
import org.tornotron.echno_backend.siteTransfer.mapper.SiteTransferMapper;
import org.tornotron.echno_backend.siteTransferItem.SiteTransferItem;
import org.tornotron.echno_backend.siteTransferItem.SiteTransferItemRepository;
import org.tornotron.echno_backend.storageLocation.StorageLocation;
import org.tornotron.echno_backend.storageLocation.StorageLocationRepository;
import org.tornotron.echno_backend.user.UserContextService;
import org.tornotron.echno_backend.user.UserRepository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for SiteTransferService. Repositories, the inventory service, the event
 * publisher, and the mapper are mocked; the entity graph is built in memory. The focus
 * is the logic this service owns: rejecting a duplicate transfer number, rejecting
 * unknown referenced entities, aggregating the per-material required quantities that feed
 * the sending-side stock check, choosing the location-scoped vs unlocated variant of
 * that check, refusing a transfer whose two sides are the same balance row or whose location
 * belongs to another project, and building one transfer item per request line.
 */
@ExtendWith(MockitoExtension.class)
class SiteTransferServiceTest {

    private static final Long ORG = 100L;
    private static final Long SENDER = 7L;
    private static final Long SENDING_PROJECT = 9L;
    private static final Long RECEIVING_PROJECT = 10L;
    private static final Long SENDING_LOCATION = 3L;
    private static final Long RECEIVING_LOCATION = 4L;
    private static final Long OTHER_PROJECT = 12L;
    private static final Long MATERIAL = 11L;

    @Mock private SiteTransferRepository siteTransferRepository;
    @Mock private SiteTransferItemRepository siteTransferItemRepository;
    @Mock private UserRepository userRepository;
    @Mock private MaterialRepository materialRepository;
    @Mock private InventoryService inventoryService;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private SiteTransferMapper siteTransferMapper;
    @Mock private TenantEntityHelper tenantEntityHelper;
    @Mock private EmployeeRepository employeeRepository;
    @Mock private ProjectRepository projectRepository;
    @Mock private StorageLocationRepository storageLocationRepository;
    @Mock private DocumentNumberAllocator documentNumberAllocator;
    @Mock private TransactionRetryTemplate retryTemplate;
    @Mock private CurrentEmployeeService currentEmployeeService;
    @Mock private UserContextService userContextService;
    @Mock private StatusTransitionRecorder statusTransitionRecorder;
    @Mock private StatusTransitionRepository statusTransitionRepository;
    @Mock private StatusTransitionMapper statusTransitionMapper;
    @Mock private SiteTransferAssetLines assetLines;

    private SiteTransferService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        TenantContext.setCurrentOrgId(ORG);
        service = new SiteTransferService(siteTransferRepository, siteTransferItemRepository, userRepository,
                materialRepository, inventoryService, eventPublisher, siteTransferMapper, tenantEntityHelper,
                employeeRepository, projectRepository, storageLocationRepository,
                documentNumberAllocator, retryTemplate, new SiteTransferReceiptReconciler(statusTransitionRecorder),
                currentEmployeeService, userContextService, statusTransitionRecorder,
                statusTransitionRepository, statusTransitionMapper, assetLines);
        // The template's own behaviour is covered by its own tests; here it just runs the work.
        lenient().when(retryTemplate.execute(anyString(), any(Predicate.class), any(Supplier.class)))
                .thenAnswer(invocation -> invocation.getArgument(2, Supplier.class).get());
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private void stubMasterLookups() {
        Employee sender = new Employee();
        sender.setId(SENDER);
        Project sending = new Project();
        sending.setId(SENDING_PROJECT);
        Project receiving = new Project();
        receiving.setId(RECEIVING_PROJECT);
        Organization org = new Organization();
        org.setId(ORG);
        lenient().when(documentNumberAllocator.issue(eq(DocumentNumberType.SITE_TRANSFER), eq(ORG), any()))
                .thenReturn("TRF-2026-000042");
        lenient().when(employeeRepository.findByIdAndOrganizationId(SENDER, ORG)).thenReturn(Optional.of(sender));
        lenient().when(projectRepository.findByIdAndOrganization_Id(SENDING_PROJECT, ORG)).thenReturn(Optional.of(sending));
        lenient().when(projectRepository.findByIdAndOrganization_Id(RECEIVING_PROJECT, ORG)).thenReturn(Optional.of(receiving));
        lenient().when(tenantEntityHelper.resolveCurrentOrganization()).thenReturn(org);
        lenient().when(siteTransferRepository.save(any(SiteTransfer.class))).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(materialRepository.findByIdAndOrganization_Id(eq(MATERIAL), eq(ORG)))
                .thenAnswer(inv -> {
                    Material m = new Material();
                    m.setId(MATERIAL);
                    return Optional.of(m);
                });
    }

    /**
     * Registers a storage location the service can resolve.
     *
     * @param id The location id the request will name.
     * @param owningProjectId The project the location belongs to, or null for an organisation-level store.
     * @return The location, already stubbed on the repository.
     */
    private StorageLocation location(Long id, Long owningProjectId) {
        StorageLocation location = new StorageLocation();
        location.setId(id);
        if (owningProjectId != null) {
            Project owner = new Project();
            owner.setId(owningProjectId);
            location.setProject(owner);
        }
        lenient().when(storageLocationRepository.findByIdAndOrganization_Id(id, ORG))
                .thenReturn(Optional.of(location));
        return location;
    }

    private SiteTransferItemDto item(Long materialId, int qty) {
        SiteTransferItemDto i = SiteTransferItemDto.builder()
                .materialId(materialId)
                .sentQuantity(qty)
                .build();
        return i;
    }

    private SiteTransferCreationDto baseDto() {
        SiteTransferCreationDto dto = SiteTransferCreationDto.builder()
                .issueDate(LocalDateTime.now())
                .sendingPerson(SENDER)
                .sendingProjectId(SENDING_PROJECT)
                .receivingProjectId(RECEIVING_PROJECT)
                .status(SiteTransferStatus.PENDING)
                .items(List.of(item(MATERIAL, 4)))
                .build();
        return dto;
    }

    @Test
    void create_takesItsNumberFromTheServerNotTheCaller() {
        stubMasterLookups();
        SiteTransferCreationDto dto = baseDto();
        when(documentNumberAllocator.siteDateOf(dto.issueDate())).thenReturn(LocalDate.of(2027, 1, 1));

        service.createSiteTransfer(dto);

        ArgumentCaptor<SiteTransfer> captor = ArgumentCaptor.forClass(SiteTransfer.class);
        verify(siteTransferRepository).save(captor.capture());
        assertThat(captor.getValue().getTransferNumber()).isEqualTo("TRF-2026-000042");
        // Numbered for the transfer's issue date on the site clock, not for today.
        verify(documentNumberAllocator).issue(DocumentNumberType.SITE_TRANSFER, ORG, LocalDate.of(2027, 1, 1));
    }

    @Test
    void create_unknownSendingProject_throwsNotFound() {
        when(employeeRepository.findByIdAndOrganizationId(SENDER, ORG))
                .thenReturn(Optional.of(new Employee()));
        when(projectRepository.findByIdAndOrganization_Id(SENDING_PROJECT, ORG)).thenReturn(Optional.empty());

        assertThatExceptionOfType(ResourceNotFoundException.class)
                .isThrownBy(() -> service.createSiteTransfer(baseDto()));

        verify(siteTransferRepository, never()).save(any());
    }

    @Test
    void create_aggregatesQuantitiesOfRepeatedMaterial_forStockCheck() {
        stubMasterLookups();
        // Same material on two lines: 4 + 6 must be summed to 10 for the single stock check.
        SiteTransferCreationDto dto = baseDto().toBuilder()
                .items(List.of(item(MATERIAL, 4), item(MATERIAL, 6)))
                .build();

        service.createSiteTransfer(dto);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<Long, Double>> captor = ArgumentCaptor.forClass(Map.class);
        verify(inventoryService).validateSufficientUnlocatedStockForMultipleItems(captor.capture(), eq(SENDING_PROJECT));
        assertThat(captor.getValue()).containsEntry(MATERIAL, 10.0);
    }

    @Test
    void create_withSendingLocation_usesLocationScopedStockCheck() {
        stubMasterLookups();
        location(SENDING_LOCATION, SENDING_PROJECT);

        SiteTransferCreationDto dto = baseDto().toBuilder()
                .sendingStorageLocationId(SENDING_LOCATION)
                .build();

        service.createSiteTransfer(dto);

        verify(inventoryService).validateSufficientStockForMultipleItemsAtLocation(any(), eq(SENDING_PROJECT), eq(SENDING_LOCATION));
        verify(inventoryService, never()).validateSufficientUnlocatedStockForMultipleItems(any(), anyLong());
    }

    @Test
    void create_happyPath_savesItemsParsesStatusAndPublishesEvent() {
        stubMasterLookups();

        service.createSiteTransfer(baseDto());

        ArgumentCaptor<SiteTransfer> transferCaptor = ArgumentCaptor.forClass(SiteTransfer.class);
        verify(siteTransferRepository).save(transferCaptor.capture());
        assertThat(transferCaptor.getValue().getStatus()).isEqualTo(SiteTransferStatus.PENDING);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SiteTransferItem>> itemsCaptor = ArgumentCaptor.forClass(List.class);
        verify(siteTransferItemRepository).saveAll(itemsCaptor.capture());
        List<SiteTransferItem> items = itemsCaptor.getValue();
        assertThat(items).hasSize(1);
        assertThat(items.get(0).getMaterial().getId()).isEqualTo(MATERIAL);
        assertThat(items.get(0).getSiteTransfer()).isNotNull();

        verify(eventPublisher).publishEvent(any(SiteTransferCreatedEvent.class));
    }

    @Test
    void create_sameProjectAndSameStorageLocation_isRefused() {
        stubMasterLookups();
        location(SENDING_LOCATION, SENDING_PROJECT);

        SiteTransferCreationDto dto = baseDto().toBuilder()
                .receivingProjectId(SENDING_PROJECT)
                .sendingStorageLocationId(SENDING_LOCATION)
                .receivingStorageLocationId(SENDING_LOCATION)
                .build();

        assertThatExceptionOfType(InvalidRequestException.class)
                .isThrownBy(() -> service.createSiteTransfer(dto))
                .withMessageContaining("nothing")
                .withMessageContaining("stock adjustment");

        verify(siteTransferRepository, never()).save(any());
        verify(eventPublisher, never()).publishEvent(any(SiteTransferCreatedEvent.class));
    }

    @Test
    void create_sameProjectAndNoLocationOnEitherSide_isRefused() {
        stubMasterLookups();

        // No location on either side is not "unscoped", it is the project's own unlocated
        // balance row, so this ends exactly where it started.
        SiteTransferCreationDto dto = baseDto().toBuilder()
                .receivingProjectId(SENDING_PROJECT)
                .build();

        assertThatExceptionOfType(InvalidRequestException.class)
                .isThrownBy(() -> service.createSiteTransfer(dto));

        verify(siteTransferRepository, never()).save(any());
        verify(eventPublisher, never()).publishEvent(any(SiteTransferCreatedEvent.class));
    }

    @Test
    void create_refusedTransfer_doesNotSpendATransferNumber() {
        stubMasterLookups();

        SiteTransferCreationDto dto = baseDto().toBuilder()
                .receivingProjectId(SENDING_PROJECT)
                .build();

        assertThatExceptionOfType(InvalidRequestException.class)
                .isThrownBy(() -> service.createSiteTransfer(dto));

        verify(documentNumberAllocator, never()).issue(any(), anyLong());
    }

    @Test
    void create_sameProjectButTwoDifferentStores_isAllowed() {
        stubMasterLookups();
        location(SENDING_LOCATION, SENDING_PROJECT);
        location(RECEIVING_LOCATION, SENDING_PROJECT);

        SiteTransferCreationDto dto = baseDto().toBuilder()
                .receivingProjectId(SENDING_PROJECT)
                .sendingStorageLocationId(SENDING_LOCATION)
                .receivingStorageLocationId(RECEIVING_LOCATION)
                .build();

        service.createSiteTransfer(dto);

        ArgumentCaptor<SiteTransfer> captor = ArgumentCaptor.forClass(SiteTransfer.class);
        verify(siteTransferRepository).save(captor.capture());
        assertThat(captor.getValue().getSendingStorageLocation().getId()).isEqualTo(SENDING_LOCATION);
        assertThat(captor.getValue().getReceivingStorageLocation().getId()).isEqualTo(RECEIVING_LOCATION);
        verify(eventPublisher).publishEvent(any(SiteTransferCreatedEvent.class));
    }

    @Test
    void create_sameProjectFromUnlocatedStockIntoAStore_isAllowed() {
        stubMasterLookups();
        location(RECEIVING_LOCATION, SENDING_PROJECT);

        // The project's unlocated balance and one of its stores are two different rows, so
        // putting stock away into a store is a real movement.
        SiteTransferCreationDto dto = baseDto().toBuilder()
                .receivingProjectId(SENDING_PROJECT)
                .receivingStorageLocationId(RECEIVING_LOCATION)
                .build();

        service.createSiteTransfer(dto);

        verify(siteTransferRepository).save(any(SiteTransfer.class));
        verify(eventPublisher).publishEvent(any(SiteTransferCreatedEvent.class));
    }

    @Test
    void create_oneOrganisationLevelStoreUsedFromTwoProjects_isAllowed() {
        stubMasterLookups();
        location(SENDING_LOCATION, null);

        // A central yard belongs to no project, so the same location id on both sides still
        // names two different balance rows when the projects differ.
        SiteTransferCreationDto dto = baseDto().toBuilder()
                .sendingStorageLocationId(SENDING_LOCATION)
                .receivingStorageLocationId(SENDING_LOCATION)
                .build();

        service.createSiteTransfer(dto);

        verify(siteTransferRepository).save(any(SiteTransfer.class));
        verify(eventPublisher).publishEvent(any(SiteTransferCreatedEvent.class));
    }

    @Test
    void create_sendingLocationOnAnotherProject_isRefused() {
        stubMasterLookups();
        location(SENDING_LOCATION, OTHER_PROJECT);

        SiteTransferCreationDto dto = baseDto().toBuilder()
                .sendingStorageLocationId(SENDING_LOCATION)
                .build();

        assertThatExceptionOfType(InvalidRequestException.class)
                .isThrownBy(() -> service.createSiteTransfer(dto))
                .withMessageContaining("cannot be used from");

        verify(siteTransferRepository, never()).save(any());
    }

    @Test
    void create_receivingLocationOnAnotherProject_isRefused() {
        stubMasterLookups();
        location(RECEIVING_LOCATION, OTHER_PROJECT);

        SiteTransferCreationDto dto = baseDto().toBuilder()
                .receivingStorageLocationId(RECEIVING_LOCATION)
                .build();

        assertThatExceptionOfType(InvalidRequestException.class)
                .isThrownBy(() -> service.createSiteTransfer(dto))
                .withMessageContaining("cannot be used from");

        verify(siteTransferRepository, never()).save(any());
    }

    @Test
    void updateStatus_unknownTransfer_throwsNotFound() {
        when(siteTransferRepository.findByIdAndOrganization_Id(5L, ORG)).thenReturn(Optional.empty());

        assertThatExceptionOfType(ResourceNotFoundException.class)
                .isThrownBy(() -> service.updateSiteTransferStatus(5L, SiteTransferStatus.COMPLETED));
    }

    /**
     * Between projects there is a lorry and a road, so the transfer is issued in transit with
     * nothing received: writing the inbound leg here asserted stock had reached a site where
     * nobody had seen it.
     */
    @Test
    void create_betweenTwoProjects_isPendingWithNothingReceived() {
        stubMasterLookups();

        service.createSiteTransfer(baseDto());

        ArgumentCaptor<SiteTransfer> captor = ArgumentCaptor.forClass(SiteTransfer.class);
        verify(siteTransferRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(SiteTransferStatus.PENDING);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SiteTransferItem>> itemsCaptor = ArgumentCaptor.forClass(List.class);
        verify(siteTransferItemRepository).saveAll(itemsCaptor.capture());
        assertThat(itemsCaptor.getValue().get(0).getReceivedQuantity()).isNull();
    }

    /**
     * Within one project the material never leaves that site's custody, so both legs are posted
     * at creation and there is nothing to confirm. Leaving it PENDING would have it waiting on a
     * confirmation that has nothing to confirm.
     */
    @Test
    void create_betweenTwoStoresOnOneProject_isCompletedAndReceivedInFull() {
        stubMasterLookups();
        location(SENDING_LOCATION, SENDING_PROJECT);
        location(RECEIVING_LOCATION, SENDING_PROJECT);

        SiteTransferCreationDto dto = baseDto().toBuilder()
                .receivingProjectId(SENDING_PROJECT)
                .sendingStorageLocationId(SENDING_LOCATION)
                .receivingStorageLocationId(RECEIVING_LOCATION)
                .build();

        service.createSiteTransfer(dto);

        ArgumentCaptor<SiteTransfer> captor = ArgumentCaptor.forClass(SiteTransfer.class);
        verify(siteTransferRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(SiteTransferStatus.COMPLETED);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SiteTransferItem>> itemsCaptor = ArgumentCaptor.forClass(List.class);
        verify(siteTransferItemRepository).saveAll(itemsCaptor.capture());
        assertThat(itemsCaptor.getValue().get(0).getReceivedQuantity()).isEqualTo(4);
    }

    /**
     * The endpoint used to write whatever status it was handed and move no stock, which is how a
     * transfer could read COMPLETED with nothing confirmed. Every state now follows from a
     * movement, so a status cannot be claimed by a payload; the refusal names the endpoint that
     * does what the caller wanted rather than leaving them at a 404.
     */
    @Test
    void updateStatus_refusesToClaimAStatusThatSaysStockMoved() {
        SiteTransfer transfer = new SiteTransfer();
        transfer.setTransferNumber("TRF-2026-000042");
        transfer.setStatus(SiteTransferStatus.PENDING);
        when(siteTransferRepository.findByIdAndOrganization_Id(5L, ORG)).thenReturn(Optional.of(transfer));

        assertThatExceptionOfType(InvalidRequestException.class)
                .isThrownBy(() -> service.updateSiteTransferStatus(5L, SiteTransferStatus.COMPLETED))
                .withMessageContaining("/receive")
                .withMessageContaining("/cancel");

        assertThat(transfer.getStatus()).isEqualTo(SiteTransferStatus.PENDING);
        verify(siteTransferRepository, never()).save(any());
    }
}
