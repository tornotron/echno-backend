package org.tornotron.echno_backend.modules.inspections;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;
import org.tornotron.echno_backend.common.dto.PresignedUpload;
import org.tornotron.echno_backend.common.dto.UploadRequest;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.common.documentnumber.DocumentNumberAllocator;
import org.tornotron.echno_backend.common.service.FileStorageService;
import org.tornotron.echno_backend.modules.inspections.domain.Inspection;
import org.tornotron.echno_backend.modules.inspections.domain.InspectionCheckItem;
import org.tornotron.echno_backend.modules.inspections.domain.InspectionDefect;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionDto;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionPhotosRequest;
import org.tornotron.echno_backend.modules.inspections.events.InspectionEventRecorder;
import org.tornotron.echno_backend.modules.inspections.events.InspectionEventType;
import org.tornotron.echno_backend.modules.inspections.mapper.InspectionMapper;
import org.tornotron.echno_backend.modules.inspections.mapper.InspectionMapperImpl;
import org.tornotron.echno_backend.modules.inspections.repositories.InspectionRepository;
import org.tornotron.echno_backend.modules.inspections.service.ChecklistTemplateService;
import org.tornotron.echno_backend.modules.inspections.service.DefectAnnotationService;
import org.tornotron.echno_backend.modules.inspections.service.InspectionService;
import org.tornotron.echno_backend.modules.inspections.service.ObservationService;
import org.tornotron.echno_backend.modules.inspections.service.TradeService;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.project.ProjectRepository;
import org.tornotron.echno_backend.project.spatial.SpatialNodeService;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * #1156: photos on check points and defects. Presign under the inspection's own prefix, then add
 * only keys issued for this inspection whose upload really finished; reads carry a display URL
 * for every stored photo.
 *
 * <p>Plain Mockito: the rules are comparisons inside the service, and the persistence contexts
 * carry no storage client.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class InspectionPhotoTest {

    private static final UUID INSPECTION_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID ITEM_ID = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
    private static final UUID DEFECT_ID = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000002");
    private static final String PREFIX = "inspection-photos/7/" + INSPECTION_ID + "/";

    @Mock private InspectionRepository inspectionRepo;
    @Mock private DocumentNumberAllocator numberGen;
    @Spy private InspectionMapper mapper = new InspectionMapperImpl();
    @Mock private TenantEntityHelper tenantEntityHelper;
    @Mock private ChecklistTemplateService checklistTemplateService;
    @Mock private TradeService tradeService;
    @Mock private DefectAnnotationService defectAnnotationService;
    @Mock private InspectionEventRecorder events;
    @Mock private SpatialNodeService spatialNodeService;
    @Mock private ObservationService observations;
    @Mock private ProjectRepository projectRepository;
    @Mock private org.tornotron.echno_backend.employee.EmployeeRepository employeeRepository;
    @Mock private EntityManager entityManager;
    @Mock private ObjectProvider<FileStorageService> fileStorage;
    @Mock private FileStorageService storage;

    @Mock private org.tornotron.echno_backend.clientremark.service.ClientRemarkGate clientRemarkGate;
    @InjectMocks
    private InspectionService service;

    private Inspection inspection;

    @BeforeEach
    void setUp() {
        inspection = new Inspection();
        inspection.setId(INSPECTION_ID);
        inspection.setInspectionNumber("INSP-0148");
        inspection.setTitle("Slab check");
        inspection.setType(InspectionType.QUALITY);
        inspection.setStatus(InspectionStatus.IN_PROGRESS);
        inspection.setVersion(4L);
        Organization org = new Organization();
        org.setId(7L);
        inspection.setOrganization(org);

        InspectionCheckItem item = new InspectionCheckItem();
        item.setId(ITEM_ID);
        item.setCategory("Surface");
        item.setCheckPoint("No hollow patches");
        item.setPhotosRequired(true);
        inspection.addCheckItem(item);

        InspectionDefect defect = new InspectionDefect();
        defect.setId(DEFECT_ID);
        defect.setDescription("Honeycombing at C4");
        inspection.addDefect(defect);

        when(inspectionRepo.findByIdScoped(INSPECTION_ID)).thenReturn(Optional.of(inspection));
        when(inspectionRepo.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(fileStorage.getIfAvailable()).thenReturn(storage);
        when(storage.keyForStoredReference(anyString())).thenAnswer(inv -> Optional.of((String) inv.getArgument(0)));
        when(storage.generateDownloadUrl(anyString(), any(Duration.class)))
                .thenAnswer(inv -> "https://store.test/" + inv.getArgument(0) + "?sig=1");
    }

    @Test
    void presignIssuesUploadUrlsUnderTheInspectionsOwnPrefixForImagesOnly() {
        when(storage.generateUploadUrl(eq(PREFIX.substring(0, PREFIX.length() - 1)), anyString(), eq("image/jpeg"),
                any(Duration.class)))
                .thenAnswer(inv -> new PresignedUpload(inv.getArgument(0) + "/k-" + inv.getArgument(1),
                        "https://store.test/put", "image/jpeg", 900));

        List<PresignedUpload> urls = service.presignPhotos(INSPECTION_ID,
                List.of(new UploadRequest("../../etc/site photo.jpg", "image/jpeg", 2048L)));

        assertThat(urls).singleElement().satisfies(u -> {
            assertThat(u.key()).startsWith(PREFIX);
            assertThat(u.key()).doesNotContain("..").doesNotContain(" ");
        });

        assertThatThrownBy(() -> service.presignPhotos(INSPECTION_ID,
                List.of(new UploadRequest("report.pdf", "application/pdf", 10L))))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("not an image");
    }

    @Test
    void aCheckPointTakesOnlyKeysIssuedForThisInspectionWhoseUploadFinished() {
        String good = PREFIX + "abc-photo.jpg";
        when(storage.objectExists(good)).thenReturn(true);

        // a key from another inspection, or another organization, is refused
        assertThatThrownBy(() -> service.addCheckItemPhotos(INSPECTION_ID, ITEM_ID,
                new InspectionPhotosRequest(List.of("inspection-photos/8/" + INSPECTION_ID + "/x.jpg"), null)))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("was not issued for this inspection");
        // so is one whose upload never completed
        assertThatThrownBy(() -> service.addCheckItemPhotos(INSPECTION_ID, ITEM_ID,
                new InspectionPhotosRequest(List.of(PREFIX + "missing.jpg"), null)))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("upload may not have completed");
        verify(inspectionRepo, never()).saveAndFlush(any());

        InspectionDto saved = service.addCheckItemPhotos(INSPECTION_ID, ITEM_ID,
                new InspectionPhotosRequest(List.of(good, good), 4L));

        assertThat(saved.checkItems().get(0).photos()).containsExactly(good);
        assertThat(saved.checkItems().get(0).photoUrls()).containsExactly("https://store.test/" + good + "?sig=1");
        verify(entityManager).lock(eq(inspection), any());
        verify(events).record(any(), eq(InspectionEventType.CHECK_ITEM_PHOTOS_CHANGED), any(), any(), any());
    }

    @Test
    void aCheckPointPhotoWaitsForAnOpenInspectionButADefectPhotoDoesNot() {
        String key = PREFIX + "after-repair.jpg";
        when(storage.objectExists(key)).thenReturn(true);
        inspection.setStatus(InspectionStatus.FAILED);

        assertThatThrownBy(() -> service.addCheckItemPhotos(INSPECTION_ID, ITEM_ID,
                new InspectionPhotosRequest(List.of(key), null)))
                .isInstanceOf(InvalidRequestException.class);

        InspectionDto saved = service.addDefectPhotos(INSPECTION_ID, DEFECT_ID,
                new InspectionPhotosRequest(List.of(key), null));
        assertThat(saved.defects().get(0).photos()).containsExactly(key);
        assertThat(saved.defects().get(0).photoUrls()).hasSize(1);

        // removing it drops the marks drawn on it too
        InspectionDto removed = service.removeDefectPhoto(INSPECTION_ID, DEFECT_ID, key, null);
        assertThat(removed.defects().get(0).photos()).isEmpty();
        verify(defectAnnotationService).removeOrphaned(inspection);
    }

    @Test
    void aStaleVersionIsRefusedBeforeAnythingIsChecked() {
        assertThatThrownBy(() -> service.addCheckItemPhotos(INSPECTION_ID, ITEM_ID,
                new InspectionPhotosRequest(List.of(PREFIX + "a.jpg"), 3L)))
                .isInstanceOf(org.tornotron.echno_backend.modules.inspections.service.InspectionVersionConflictException.class);
        verify(storage, never()).objectExists(anyString());
    }
}
