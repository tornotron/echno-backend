package org.tornotron.echno_backend.modules.inspections.service;

import org.tornotron.echno_backend.clientremark.ClientRemarkItemType;
import org.tornotron.echno_backend.clientremark.service.ClientRemarkGate;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.common.service.CurrentEmployeeService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.AbstractQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Root;
import org.hibernate.query.criteria.JpaExpression;
import org.springframework.beans.factory.annotation.Autowired;
import org.tornotron.echno_backend.common.stats.SpecificationAggregates;
import org.tornotron.echno_backend.common.time.SiteClock;
import org.tornotron.echno_backend.common.time.SiteClockConfiguration;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionStatsDto;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.Set;
import jakarta.persistence.LockModeType;
import jakarta.persistence.OptimisticLockException;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.tornotron.echno_backend.common.dto.PresignedUpload;
import org.tornotron.echno_backend.common.dto.UploadRequest;
import org.tornotron.echno_backend.common.service.FileStorageService;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionPhotosRequest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.tornotron.echno_backend.modules.access.api.ProjectReach;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionListFilter;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionSummaryDto;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.common.documentnumber.DocumentNumberAllocator;
import org.tornotron.echno_backend.common.documentnumber.DocumentNumberType;
import org.tornotron.echno_backend.modules.inspections.CheckItemStatus;
import org.tornotron.echno_backend.modules.inspections.DefectStatus;
import org.tornotron.echno_backend.modules.inspections.InspectionCategory;
import org.tornotron.echno_backend.modules.inspections.InspectionResult;
import org.tornotron.echno_backend.modules.inspections.InspectionStatus;
import org.tornotron.echno_backend.modules.inspections.domain.OrgTrade;
import org.tornotron.echno_backend.modules.inspections.InspectionType;
import org.tornotron.echno_backend.modules.inspections.domain.Inspection;
import org.tornotron.echno_backend.modules.inspections.domain.InspectionCheckItem;
import org.tornotron.echno_backend.modules.inspections.domain.InspectionDefect;
import org.tornotron.echno_backend.modules.inspections.dtos.CreateInspectionRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionCheckItemRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionDefectRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionCheckItemDto;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionDefectDto;
import org.tornotron.echno_backend.modules.inspections.dtos.InspectionDto;
import org.tornotron.echno_backend.modules.inspections.dtos.RecordCheckItemRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.UpdateInspectionRequest;
import org.tornotron.echno_backend.modules.inspections.events.InspectionEventChanges;
import org.tornotron.echno_backend.modules.inspections.events.InspectionEventRecorder;
import org.tornotron.echno_backend.modules.inspections.events.InspectionEventSubject;
import org.tornotron.echno_backend.modules.inspections.events.InspectionEventType;
import org.tornotron.echno_backend.modules.inspections.mapper.InspectionMapper;
import org.tornotron.echno_backend.project.ProjectName;
import org.tornotron.echno_backend.project.ProjectRepository;
import org.tornotron.echno_backend.project.spatial.SpatialLevel;
import org.tornotron.echno_backend.project.spatial.SpatialNode;
import org.tornotron.echno_backend.project.spatial.SpatialNodeService;
import org.tornotron.echno_backend.project.spatial.dto.SpatialPathSegment;
import org.tornotron.echno_backend.modules.inspections.repositories.InspectionRepository;
import org.tornotron.echno_backend.modules.inspections.repositories.InspectionSpecifications;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.Locale;
import java.util.List;
import org.tornotron.echno_backend.modules.inspections.DefectSeverity;
import java.util.Map;
import java.time.LocalDateTime;
import java.time.LocalDate;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * CRUD + list for site inspections. This increment does no workflow beyond the
 * status field: status and result are set directly from the request, and the
 * summary counts (total, passed, failed check points and defects found) are
 * recomputed from the supplied check items and defects on every save.
 *
 * <p>Creating an inspection for a trade the organization has an active checklist
 * template for starts it from a copy of that template's check points, so an
 * inspector opens a ready checklist instead of an empty one. See
 * {@link #applyChildrenAndCounts} for when the template is consulted.
 *
 * <p>An update rebuilds the check items and defects wholesale from the payload, so
 * every child row is deleted and reinserted under a new id. That is why the marks
 * drawn over defect photos are not children of the defect row, and why the update
 * path has to sweep the ones whose photo the payload no longer carries. See
 * {@code DefectPhotoAnnotation}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InspectionService {

    /** Where check point and defect photos are stored, under organization and inspection. */
    static final String PHOTO_FOLDER = "inspection-photos";
    private static final Duration PHOTO_UPLOAD_EXPIRY = Duration.ofMinutes(15);
    private static final Duration PHOTO_VIEW_EXPIRY = Duration.ofHours(1);
    private static final int MAX_PHOTOS_PER_CALL = 20;
    private static final int MAX_PHOTOS_PER_ENTRY = 50;

    private final InspectionRepository inspectionRepo;
    private final DocumentNumberAllocator numberGen;
    private final InspectionMapper mapper;
    private final TenantEntityHelper tenantEntityHelper;
    private final ChecklistTemplateService checklistTemplateService;
    private final TradeService tradeService;
    private final DefectAnnotationService defectAnnotationService;
    private final InspectionEventRecorder events;
    private final SpatialNodeService spatialNodeService;
    private final ObservationService observations;
    private final ProjectRepository projectRepository;
    private final EntityManager entityManager;
    private final EmployeeRepository employeeRepository;
    private final ClientRemarkGate clientRemarkGate;
    // Optional so the persistence test contexts, which carry no storage client, still build.
    // Reads then return no photo URLs; the photo endpoints need it and say so.
    private final ObjectProvider<FileStorageService> fileStorage;

    /** "Today", for what is overdue, is a site date, read in the sites' zone (#1109). */
    private Clock siteClock = SiteClockConfiguration.defaultClock();

    // Optional so a test context that imports this class alone keeps the default site zone.
    @Autowired(required = false)
    void setSiteClock(@SiteClock Clock siteClock) {
        this.siteClock = siteClock;
    }

    private CurrentEmployeeService currentEmployeeService;

    // Optional for the same reason; only a mine=true figures read needs it.
    @Autowired(required = false)
    void setCurrentEmployeeService(CurrentEmployeeService currentEmployeeService) {
        this.currentEmployeeService = currentEmployeeService;
    }

    @Transactional(readOnly = true)
    public InspectionDto findById(UUID id) {
        return present(inspectionRepo.findByIdScoped(id)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Inspection with ID " + id + " was not found")));
    }

    @Transactional(readOnly = true)
    public Page<InspectionDto> findAll(Long projectId,
                                       InspectionStatus status,
                                       InspectionType type,
                                       InspectionCategory category,
                                       String trade,
                                       UUID tradeId,
                                       InspectionResult result,
                                       Pageable pageable) {
        return findAll(projectId, status, type, category, trade, tradeId, result, null, pageable);
    }

    /**
     * As above with the site-structure filter: {@code spatialNodeId} matches inspections on
     * that node and on every node under it. A node the caller cannot see (another tenant or
     * an unknown id) matches nothing rather than everything.
     */
    @Transactional(readOnly = true)
    public Page<InspectionDto> findAll(Long projectId,
                                       InspectionStatus status,
                                       InspectionType type,
                                       InspectionCategory category,
                                       String trade,
                                       UUID tradeId,
                                       InspectionResult result,
                                       UUID spatialNodeId,
                                       Pageable pageable) {
        return findAll(projectId, status, type, category, trade, tradeId, result, spatialNodeId,
                ProjectReach.all(), pageable);
    }

    /**
     * As above, narrowed in the query to the projects a reader reaches, for the list a caller asks
     * for; the page and its total count only those.
     */
    @Transactional(readOnly = true)
    public Page<InspectionDto> findAll(Long projectId,
                                       InspectionStatus status,
                                       InspectionType type,
                                       InspectionCategory category,
                                       String trade,
                                       UUID tradeId,
                                       InspectionResult result,
                                       UUID spatialNodeId,
                                       ProjectReach reach,
                                       Pageable pageable) {
        return findAll(new InspectionListFilter(projectId, status, type, category, trade, tradeId, result,
                spatialNodeId, null, null, null), reach, pageable);
    }

    /**
     * The full records matching a filter, narrowed in the query to the projects a reader reaches,
     * each with its project and inspector named from one read per page (#1154).
     */
    @Transactional(readOnly = true)
    public Page<InspectionDto> findAll(InspectionListFilter filter, ProjectReach reach, Pageable pageable) {
        Page<Inspection> page = inspectionRepo.findAll(specFor(filter, reach), pageable);
        Names names = namesFor(page.getContent());
        return page.map(i -> names.apply(withSpatialPaths(mapper.toDto(i))));
    }

    /**
     * List rows for the same filter (#1154): the scalar fields with the project and inspector
     * named, and no check items or defects, so a page of cards does not carry every checklist.
     */
    @Transactional(readOnly = true)
    public Page<InspectionSummaryDto> findSummaries(InspectionListFilter filter, ProjectReach reach,
                                                    Pageable pageable) {
        Page<Inspection> page = inspectionRepo.findAll(specFor(filter, reach), pageable);
        Names names = namesFor(page.getContent());
        return page.map(i -> names.apply(mapper.toSummaryDto(i)));
    }

    /**
     * The figures of {@link #stats(InspectionListFilter, ProjectReach)}, narrowed with {@code mine} to the
     * inspections the caller is the inspector of, in place of any inspector the filter names. A caller with no
     * employee record in this organization has none, so every count is zero.
     */
    @Transactional(readOnly = true)
    public InspectionStatsDto stats(InspectionListFilter filter, ProjectReach reach, boolean mine) {
        if (!mine) {
            return stats(filter, reach);
        }
        Long employeeId = currentEmployeeService.currentEmployee().map(Employee::getId).orElse(null);
        // With no record there is nothing of the caller's own, so nothing is in reach.
        return employeeId == null
                ? stats(filter, ProjectReach.none())
                : stats(filter.withInspector(employeeId), reach);
    }

    /**
     * Headline figures for the inspections a filter matches, counted in the database over the
     * listing's own specification, project reach included, so a caller limited to some projects
     * gets figures for those projects only (#1130). The filter's status and result are ignored:
     * the figures break down by them. With both {@code from} and {@code to}, the same figures for
     * the period of equal length just before are attached.
     *
     * @throws InvalidRequestException if from is after to.
     */
    @Transactional(readOnly = true)
    public InspectionStatsDto stats(InspectionListFilter filter, ProjectReach reach) {
        InspectionListFilter counted = filter.forStats();
        InspectionStatsDto current = statsFor(counted, reach);
        if (counted.from() == null || counted.to() == null) {
            return current;
        }
        long days = ChronoUnit.DAYS.between(counted.from(), counted.to()) + 1;
        return current.withPreviousPeriod(statsFor(
                counted.withPeriod(counted.from().minusDays(days), counted.from().minusDays(1)), reach));
    }

    private InspectionStatsDto statsFor(InspectionListFilter filter, ProjectReach reach) {
        Specification<Inspection> spec = specFor(filter, reach);
        List<Tuple> rows = SpecificationAggregates.groupBy(entityManager, Inspection.class, spec,
                new SpecificationAggregates.Shape<>() {
                    @Override
                    public List<Expression<?>> groups(Root<Inspection> root, CriteriaBuilder cb) {
                        return List.of(root.get("status"), root.get("category"), root.get("result"));
                    }

                    @Override
                    public List<Expression<?>> measures(Root<Inspection> root, AbstractQuery<?> query, CriteriaBuilder cb) {
                        return List.of(cb.count(root), cb.sum(root.<Integer>get("defectsFound")),
                                cb.sum(complianceScore(root, cb)));
                    }
                });

        Map<InspectionStatus, Long> byStatus = SpecificationAggregates.tally(InspectionStatus.class);
        Map<InspectionCategory, Long> byCategory = SpecificationAggregates.tally(InspectionCategory.class);
        Map<InspectionResult, Long> byResult = SpecificationAggregates.tally(InspectionResult.class);
        long total = 0;
        long defects = 0;
        double complianceSum = 0;
        for (Tuple row : rows) {
            InspectionStatus status = (InspectionStatus) row.get(0);
            long count = SpecificationAggregates.asLong(row.get(3));
            SpecificationAggregates.add(byStatus, status, count);
            SpecificationAggregates.add(byCategory, (InspectionCategory) row.get(1), count);
            SpecificationAggregates.add(byResult, (InspectionResult) row.get(2), count);
            total += count;
            defects += SpecificationAggregates.asLong(row.get(4));
            if (CONCLUDED_FOR_STATS.contains(status)) {
                complianceSum += SpecificationAggregates.asDouble(row.get(5));
            }
        }
        long passed = byStatus.getOrDefault(InspectionStatus.PASSED, 0L)
                + byStatus.getOrDefault(InspectionStatus.PASSED_WITH_REMARKS, 0L);
        long failed = byStatus.getOrDefault(InspectionStatus.FAILED, 0L);
        long awaitingVerdict = byStatus.getOrDefault(InspectionStatus.COMPLETED, 0L);
        long concluded = passed + failed + awaitingVerdict;
        long open = byStatus.getOrDefault(InspectionStatus.SCHEDULED, 0L)
                + byStatus.getOrDefault(InspectionStatus.IN_PROGRESS, 0L);
        long overdue = open == 0 ? 0
                : inspectionRepo.count(spec.and(InspectionSpecifications.overdueOn(LocalDate.now(siteClock))));

        return new InspectionStatsDto(total,
                SpecificationAggregates.breakdown(InspectionStatus.class, byStatus, InspectionStatus::getValue),
                SpecificationAggregates.breakdown(InspectionCategory.class, byCategory, InspectionCategory::getValue),
                SpecificationAggregates.breakdown(InspectionResult.class, byResult, InspectionResult::getValue),
                open, overdue, concluded, awaitingVerdict, passed, failed,
                SpecificationAggregates.percent(passed, passed + failed), defects,
                SpecificationAggregates.mean(complianceSum, concluded), filter.from(), filter.to(), null);
    }

    /** The statuses whose checklist score is final, and that the average compliance is taken over. */
    private static final Set<InspectionStatus> CONCLUDED_FOR_STATS = EnumSet.of(InspectionStatus.COMPLETED,
            InspectionStatus.PASSED, InspectionStatus.PASSED_WITH_REMARKS, InspectionStatus.FAILED);

    /**
     * One inspection's checklist score in SQL: passed check points over assessed ones, as a
     * percentage, and 0 when none is assessed. The same rule the web client applied row by row.
     * Both counts are cast to floating point first, since CockroachDB will not multiply or divide
     * an integer by a float.
     */
    private static Expression<Double> complianceScore(Root<Inspection> root, CriteriaBuilder cb) {
        // A real SQL cast: CockroachDB will not mix the integer columns with a float,
        // and Expression.as only retypes the expression without casting it.
        Expression<Double> passed = asFloat(root.get("passedCheckPoints"));
        Expression<Double> assessed = cb.sum(passed, asFloat(root.get("failedCheckPoints")));
        return cb.<Double>selectCase()
                .when(cb.gt(assessed, 0.0), cb.prod(cb.quot(passed, assessed).as(Double.class), 100.0))
                .otherwise(0.0);
    }

    private static Expression<Double> asFloat(Path<Integer> column) {
        return ((JpaExpression<Integer>) column).cast(Double.class);
    }

    private Specification<Inspection> specFor(InspectionListFilter f, ProjectReach reach) {
        if (f.from() != null && f.to() != null && f.from().isAfter(f.to())) {
            throw new InvalidRequestException("from (" + f.from() + ") is after to (" + f.to() + ")");
        }
        String prefix = f.spatialNodeId() == null ? null
                : spatialNodeService.subtreePathPrefix(f.spatialNodeId()).orElse(InspectionSpecifications.NO_MATCH);
        return InspectionSpecifications.withFilters(f.projectId(), f.status(), f.type(), f.category(),
                        f.trade(), f.tradeId(), f.result(), prefix)
                .and(InspectionSpecifications.matching(f.search()))
                .and(InspectionSpecifications.scheduledBetween(f.from(), f.to()))
                .and(InspectionSpecifications.inspectedBy(f.inspectorId()))
                .and(InspectionSpecifications.reachedBy(reach));
    }

    /** One inspection as the API returns it: breadcrumbs filled in, project and inspector named. */
    private InspectionDto present(Inspection inspection) {
        return namesFor(List.of(inspection)).apply(withSpatialPaths(mapper.toDto(inspection)));
    }

    /**
     * The project and inspector names for a set of inspections: one read over projects and one
     * over employees, however many inspections there are. An id that resolves to nothing in this
     * tenant leaves its name null rather than failing the page.
     */
    private Names namesFor(Collection<Inspection> inspections) {
        List<Long> projectIds = inspections.stream().map(Inspection::getProjectId)
                .filter(Objects::nonNull).distinct().toList();
        List<Long> inspectorIds = inspections.stream().map(Inspection::getInspectorId)
                .filter(Objects::nonNull).distinct().toList();
        Map<Long, String> projects = projectIds.isEmpty() ? Map.of()
                : projectRepository.findNamesByIds(projectIds).stream()
                        .collect(Collectors.toMap(ProjectName::id, ProjectName::projectName, (a, b) -> a));
        Long orgId = TenantContext.getCurrentOrgId();
        Map<Long, String> inspectors = inspectorIds.isEmpty() || orgId == null ? Map.of()
                : employeeRepository.findNamesByIds(orgId, inspectorIds).stream()
                        .filter(e -> e.getEmployeeName() != null)
                        .collect(Collectors.toMap(EmployeeRepository.EmployeeName::getId,
                                EmployeeRepository.EmployeeName::getEmployeeName, (a, b) -> a));
        return new Names(projects, inspectors);
    }

    private record Names(Map<Long, String> projects, Map<Long, String> inspectors) {
        InspectionDto apply(InspectionDto dto) {
            if (dto == null) {
                return null;
            }
            return dto.withNames(nameOf(projects, dto.projectId()), nameOf(inspectors, dto.inspectorId()));
        }

        InspectionSummaryDto apply(InspectionSummaryDto dto) {
            return dto.withNames(nameOf(projects, dto.projectId()), nameOf(inspectors, dto.inspectorId()));
        }

        private static String nameOf(Map<Long, String> names, Long id) {
            return id == null ? null : names.get(id);
        }
    }

    /**
     * Schedules an inspection under the next number. When no check points are sent, they come from
     * the applicable checklist template.
     */
    @Transactional
    public InspectionDto create(CreateInspectionRequest req) {
        Inspection inspection = new Inspection();
        inspection.setInspectionNumber(numberGen.issue(DocumentNumberType.INSPECTION, TenantContext.getCurrentOrgId()));
        inspection.setTitle(req.title());
        inspection.setType(req.type());
        inspection.setCategory(categoryFor(req.category(), req.type()));
        inspection.setTradeRef(tradeService.resolve(req.trade(), req.tradeId()));
        inspection.setStatus(InspectionStatus.SCHEDULED);
        inspection.setProjectId(req.projectId());
        inspection.setLocation(req.location());
        inspection.setAreaInspected(req.areaInspected());
        inspection.setDrawingReference(req.drawingReference());
        inspection.setSpatialNodeId(resolveSpatialNode(req.projectId(), req.spatialNodeId(), null));
        inspection.setScheduledDate(req.scheduledDate());
        inspection.setScheduledTime(req.scheduledTime());
        inspection.setActualStartTime(req.actualStartTime());
        inspection.setActualEndTime(req.actualEndTime());
        inspection.setDuration(req.duration());
        inspection.setInspectorId(req.inspectorId());
        inspection.setContractorId(req.contractorId());
        inspection.setClientRepresentative(req.clientRepresentative());
        replaceAll(inspection.getAttendees(), req.attendees());
        inspection.setWeatherConditions(req.weatherConditions());
        inspection.setTemperature(req.temperature());
        inspection.setOrganization(tenantEntityHelper.resolveCurrentOrganization());

        ChecklistGate.requireRemarksOnNotDone(req.checkItems());
        applyChildrenAndCounts(inspection, req.checkItems(), req.defects());
        instantiateTemplateIfEmpty(inspection);

        Inspection saved = inspectionRepo.saveAndFlush(inspection);
        recordCreation(saved);
        observations.recordImplicit(saved);
        log.info("Created inspection {}", saved.getInspectionNumber());
        return present(saved);
    }

    /**
     * Replaces an inspection, except for the project it is against, and gates the
     * submission on the checklist. The project is
     * chosen when the inspection is created and is fixed from then on: a statutory
     * approval has to keep a permanent, traceable relationship with the project it
     * was obtained for, and a compliance inspection is additionally identified by
     * its project (the duplicate check is keyed on project plus rule code), so
     * moving one would let the same compliance be generated twice for the original
     * project.
     *
     * @param id  Id of the inspection to replace.
     * @param req The replacement payload. Its project id may repeat the stored one
     *            or be omitted, but it may not name a different project.
     * @throws ResourceNotFoundException    if no such inspection exists in this tenant.
     * @throws InvalidRequestException      if the payload names a different project, or
     *                                      marks a check point not done with no remark.
     * @throws ChecklistIncompleteException if the status move submits the inspection for
     *                                      a verdict while a check point is still pending.
     *                                      See {@link ChecklistGate}.
     * @throws RequiredPhotosMissingException if the status move submits the inspection while a
     *                                      passed or failed check point that requires a photo
     *                                      carries none.
     * @throws InspectionVersionConflictException if the payload names a version that is no
     *                                      longer current: someone else saved in between.
     */
    @Transactional
    public InspectionDto update(UUID id, UpdateInspectionRequest req) {
        Inspection inspection = inspectionRepo.findByIdScoped(id)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Inspection with ID " + id + " was not found"));
        clientRemarkGate.requireNoOpenRemark(ClientRemarkItemType.INSPECTION, inspection.getId());

        requireCurrentVersion(inspection, req.version());
        requireSameProject(inspection, req.projectId());
        InspectionSnapshot before = InspectionSnapshot.of(inspection);
        List<UUID> oldItemIds = inspection.getCheckItems().stream().map(InspectionCheckItem::getId).toList();

        // Everything that can refuse the payload runs before the entity is touched,
        // so a refusal leaves nothing half-applied. The lifecycle check goes first so
        // an illegal move is named as such rather than as an incomplete checklist;
        // then the checklist is judged on the payload, which is the record being
        // submitted, with the stored ids the client already holds reported by position.
        requireLifecycleMove(inspection, req.status());
        ChecklistGate.requireRemarksOnNotDone(req.checkItems());
        if (inspection.getStatus().submitsTo(req.status())) {
            ChecklistGate.requireAnswered(inspection, req.checkItems(), oldItemIds);
            ChecklistGate.requirePhotos(inspection, req.checkItems(), List.copyOf(inspection.getCheckItems()));
        }

        inspection.setTitle(req.title());
        inspection.setType(req.type());
        inspection.setCategory(categoryFor(req.category(), req.type()));
        inspection.setTradeRef(tradeService.resolve(req.trade(), req.tradeId()));
        inspection.setStatus(req.status());
        inspection.setResult(req.result());
        inspection.setLocation(req.location());
        inspection.setAreaInspected(req.areaInspected());
        inspection.setDrawingReference(req.drawingReference());
        inspection.setSpatialNodeId(resolveSpatialNode(inspection.getProjectId(), req.spatialNodeId(),
                inspection.getSpatialNodeId()));
        inspection.setScheduledDate(req.scheduledDate());
        inspection.setScheduledTime(req.scheduledTime());
        inspection.setActualStartTime(req.actualStartTime());
        inspection.setActualEndTime(req.actualEndTime());
        inspection.setDuration(req.duration());
        inspection.setInspectorId(req.inspectorId());
        inspection.setContractorId(req.contractorId());
        inspection.setClientRepresentative(req.clientRepresentative());
        replaceAll(inspection.getAttendees(), req.attendees());
        inspection.setWeatherConditions(req.weatherConditions());
        inspection.setTemperature(req.temperature());

        List<UUID> oldDefectIds = inspection.getDefects().stream().map(InspectionDefect::getId).toList();
        List<UUID> oldDefectObservationIds = new ArrayList<>();
        inspection.getDefects().forEach(d -> oldDefectObservationIds.add(d.getObservationId()));

        inspection.getCheckItems().clear();
        inspection.getDefects().clear();
        applyChildrenAndCounts(inspection, req.checkItems(), req.defects());

        Inspection saved = saveBumpingVersion(inspection);
        defectAnnotationService.removeOrphaned(saved);
        recordUpdate(before, saved);
        observations.carryOver(oldItemIds, oldDefectIds, oldDefectObservationIds, saved);
        log.info("Updated inspection {}", saved.getInspectionNumber());
        return present(saved);
    }

    /**
     * Records one check point without touching the rest of the inspection (#1155).
     *
     * <p>The full update replaces the whole checklist, so two people saving the same inspection
     * from different copies used to erase each other's results. Saving one check point at a time
     * leaves every other check point as it is in the database, so two inspectors on different
     * check points never clash. The inspection's version still moves, which is what makes a
     * later full update from a copy read before this save fail with 409 instead of putting the
     * old result back.
     *
     * <p>Only an open inspection (suggested, scheduled or in progress) takes a single check
     * point: once it is submitted or concluded the checklist is part of a verdict and changes
     * only through the full update and its lifecycle check.
     *
     * @param id      The inspection.
     * @param itemId  The check point, as the inspection's checkItems list returns it. Ids change
     *                when a full update rebuilds the checklist, so a 404 here means reload.
     * @param req     The fields to change; nulls keep the stored value.
     * @throws ResourceNotFoundException          no such inspection in this tenant, or no such
     *                                            check point on it.
     * @throws InvalidRequestException            the inspection is no longer open, the status is
     *                                            pending, or not-done is left without a remark.
     * @throws InspectionVersionConflictException the request names a version that is no longer
     *                                            current.
     */
    @Transactional
    public InspectionDto recordCheckItem(UUID id, UUID itemId, RecordCheckItemRequest req) {
        Inspection inspection = requireInspection(id);
        clientRemarkGate.requireNoOpenRemark(ClientRemarkItemType.INSPECTION, inspection.getId());
        requireCurrentVersion(inspection, req.version());
        InspectionCheckItem item = requireCheckItem(inspection, itemId);
        requireOpenForCheckItems(inspection);
        if (req.status() == CheckItemStatus.PENDING) {
            throw new InvalidRequestException("A recorded check point needs a result, not pending.");
        }

        CheckItemStatus status = req.status() != null ? req.status() : item.getStatus();
        String remarks = req.remarks() != null ? blankToNull(req.remarks()) : item.getRemarks();
        String measurement = req.measurement() != null ? blankToNull(req.measurement()) : item.getMeasurement();
        ChecklistGate.requireRemarkWhenNotDone(status, remarks, item.getCategory(), item.getCheckPoint());

        CheckItemSnapshot old = CheckItemSnapshot.of(item);
        item.setStatus(status);
        item.setRemarks(remarks);
        item.setMeasurement(measurement);
        item.setDeviation(MeasurementDeviation.of(measurement, item.getExpectedValue()));
        recountCheckPoints(inspection);

        Inspection saved = saveBumpingVersion(inspection);
        recordCheckItemChange(old, item);
        log.info("Recorded check point {} on inspection {}", item.getId(), saved.getInspectionNumber());
        return present(saved);
    }

    /**
     * Step one of adding photos to a check point or a defect (#1156): a short-lived PUT URL per
     * declared image, under this inspection's own storage prefix. The client uploads each file
     * straight to storage, then names the returned keys on {@link #addCheckItemPhotos} or
     * {@link #addDefectPhotos}. Nothing is recorded until then.
     *
     * @throws ResourceNotFoundException no such inspection in this tenant.
     * @throws InvalidRequestException   nothing declared, too many, a file without a name, or a
     *                                   content type that is not an image.
     */
    @Transactional(readOnly = true)
    public List<PresignedUpload> presignPhotos(UUID id, List<UploadRequest> uploads) {
        Inspection inspection = requireInspection(id);
        clientRemarkGate.requireNoOpenRemark(ClientRemarkItemType.INSPECTION, inspection.getId());
        if (uploads == null || uploads.isEmpty()) {
            throw new InvalidRequestException("Declare at least one photo to upload.");
        }
        if (uploads.size() > MAX_PHOTOS_PER_CALL) {
            throw new InvalidRequestException("At most " + MAX_PHOTOS_PER_CALL + " photos can be presigned at once.");
        }
        FileStorageService storage = storage();
        String folder = photoFolder(inspection);
        List<PresignedUpload> presigned = new ArrayList<>();
        for (UploadRequest upload : uploads) {
            if (upload.filename() == null || upload.filename().isBlank()) {
                throw new InvalidRequestException("Each photo needs a filename.");
            }
            if (upload.contentType() == null || !upload.contentType().toLowerCase(Locale.ROOT).startsWith("image/")) {
                throw new InvalidRequestException("\"" + upload.filename() + "\" is not an image; send an image/* content type.");
            }
            presigned.add(storage.generateUploadUrl(folder, safeFilename(upload.filename()),
                    upload.contentType(), PHOTO_UPLOAD_EXPIRY));
        }
        return presigned;
    }

    /**
     * Step two for a check point: adds the uploaded photos to it, after confirming each key lies
     * under this inspection's prefix and the object is really in storage. Only while the inspection
     * is open, as for recording the check point itself. A key the check point already carries is
     * not added twice.
     *
     * @throws ResourceNotFoundException          no such inspection, or the check point is not on it.
     * @throws InvalidRequestException            the inspection is not open, a key is not one issued
     *                                            for this inspection, or its upload never completed.
     * @throws InspectionVersionConflictException a stale version was sent.
     */
    @Transactional
    public InspectionDto addCheckItemPhotos(UUID id, UUID itemId, InspectionPhotosRequest req) {
        Inspection inspection = requireInspection(id);
        clientRemarkGate.requireNoOpenRemark(ClientRemarkItemType.INSPECTION, inspection.getId());
        requireCurrentVersion(inspection, req.version());
        InspectionCheckItem item = requireCheckItem(inspection, itemId);
        requireOpenForCheckItems(inspection);
        List<String> before = List.copyOf(item.getPhotos());
        List<String> keys = verifiedPhotoKeys(inspection, req.keys());
        keys.stream().filter(k -> !item.getPhotos().contains(k)).forEach(item.getPhotos()::add);
        requirePhotoLimit(item.getPhotos());
        Inspection saved = saveBumpingVersion(inspection);
        recordPhotos(InspectionEventSubject.checkItem(item), InspectionEventType.CHECK_ITEM_PHOTOS_CHANGED,
                before, item.getPhotos(), item.getCheckPoint());
        return present(saved);
    }

    /**
     * Removes one photo from a check point, while the inspection is open. The stored object is left
     * in place: the removal can still roll back, and a key is never reissued.
     */
    @Transactional
    public InspectionDto removeCheckItemPhoto(UUID id, UUID itemId, String key, Long version) {
        Inspection inspection = requireInspection(id);
        clientRemarkGate.requireNoOpenRemark(ClientRemarkItemType.INSPECTION, inspection.getId());
        requireCurrentVersion(inspection, version);
        InspectionCheckItem item = requireCheckItem(inspection, itemId);
        requireOpenForCheckItems(inspection);
        List<String> before = List.copyOf(item.getPhotos());
        if (!item.getPhotos().remove(key)) {
            throw new ResourceNotFoundException("Check point " + itemId + " carries no photo " + key);
        }
        Inspection saved = saveBumpingVersion(inspection);
        recordPhotos(InspectionEventSubject.checkItem(item), InspectionEventType.CHECK_ITEM_PHOTOS_CHANGED,
                before, item.getPhotos(), item.getCheckPoint());
        return present(saved);
    }

    /**
     * Step two for a defect, as {@link #addCheckItemPhotos}. A defect keeps taking photos after the
     * inspection is concluded, since the corrective work is photographed later; only a cancelled
     * inspection refuses.
     */
    @Transactional
    public InspectionDto addDefectPhotos(UUID id, UUID defectId, InspectionPhotosRequest req) {
        Inspection inspection = requireInspection(id);
        clientRemarkGate.requireNoOpenRemark(ClientRemarkItemType.INSPECTION, inspection.getId());
        requireCurrentVersion(inspection, req.version());
        InspectionDefect defect = requireDefect(inspection, defectId);
        requireNotCancelled(inspection);
        List<String> before = List.copyOf(defect.getPhotos());
        List<String> keys = verifiedPhotoKeys(inspection, req.keys());
        keys.stream().filter(k -> !defect.getPhotos().contains(k)).forEach(defect.getPhotos()::add);
        requirePhotoLimit(defect.getPhotos());
        Inspection saved = saveBumpingVersion(inspection);
        recordPhotos(InspectionEventSubject.defect(defect), InspectionEventType.DEFECT_PHOTOS_CHANGED,
                before, defect.getPhotos(), defect.getDescription());
        return present(saved);
    }

    /** Removes one photo from a defect, with any marks drawn on it. */
    @Transactional
    public InspectionDto removeDefectPhoto(UUID id, UUID defectId, String key, Long version) {
        Inspection inspection = requireInspection(id);
        clientRemarkGate.requireNoOpenRemark(ClientRemarkItemType.INSPECTION, inspection.getId());
        requireCurrentVersion(inspection, version);
        InspectionDefect defect = requireDefect(inspection, defectId);
        requireNotCancelled(inspection);
        List<String> before = List.copyOf(defect.getPhotos());
        if (!defect.getPhotos().remove(key)) {
            throw new ResourceNotFoundException("Defect " + defectId + " carries no photo " + key);
        }
        Inspection saved = saveBumpingVersion(inspection);
        defectAnnotationService.removeOrphaned(saved);
        recordPhotos(InspectionEventSubject.defect(defect), InspectionEventType.DEFECT_PHOTOS_CHANGED,
                before, defect.getPhotos(), defect.getDescription());
        return present(saved);
    }

    private Inspection requireInspection(UUID id) {
        return inspectionRepo.findByIdScoped(id)
                .orElseThrow(() -> new ResourceNotFoundException("Inspection with ID " + id + " was not found"));
    }

    private static InspectionCheckItem requireCheckItem(Inspection inspection, UUID itemId) {
        return inspection.getCheckItems().stream()
                .filter(c -> itemId.equals(c.getId()))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Check point " + itemId + " is not on inspection " + inspection.getInspectionNumber()
                                + ". The checklist may have been saved since; reload the inspection."));
    }

    private static InspectionDefect requireDefect(Inspection inspection, UUID defectId) {
        return inspection.getDefects().stream()
                .filter(d -> defectId.equals(d.getId()))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Defect " + defectId + " is not on inspection " + inspection.getInspectionNumber()
                                + ". The defects may have been saved since; reload the inspection."));
    }

    private static void requireOpenForCheckItems(Inspection inspection) {
        if (!inspection.getStatus().isOpen()) {
            throw new InvalidRequestException(
                    "Inspection " + inspection.getInspectionNumber() + " is " + inspection.getStatus().getValue()
                            + ". A check point can be recorded on its own only while the inspection is "
                            + "suggested, scheduled or in progress.");
        }
    }

    private static void requireNotCancelled(Inspection inspection) {
        if (inspection.getStatus() == InspectionStatus.CANCELLED) {
            throw new InvalidRequestException(
                    "Inspection " + inspection.getInspectionNumber() + " is cancelled and takes no more photos.");
        }
    }

    private static void requirePhotoLimit(List<String> photos) {
        if (photos.size() > MAX_PHOTOS_PER_ENTRY) {
            throw new InvalidRequestException("A check point or defect holds at most " + MAX_PHOTOS_PER_ENTRY + " photos.");
        }
    }

    /**
     * The keys a client may attach to this inspection: issued under its own prefix by
     * {@link #presignPhotos}, and present in storage. A key from another inspection or another
     * organization, or one whose upload never finished, is refused rather than recorded.
     */
    private List<String> verifiedPhotoKeys(Inspection inspection, List<String> keys) {
        FileStorageService storage = storage();
        String prefix = photoFolder(inspection) + "/";
        List<String> verified = new ArrayList<>();
        for (String raw : keys) {
            String key = raw == null ? "" : raw.trim();
            if (!key.startsWith(prefix) || key.contains("..")) {
                throw new InvalidRequestException("\"" + key + "\" was not issued for this inspection's photos.");
            }
            if (!storage.objectExists(key)) {
                throw new InvalidRequestException("No uploaded photo was found for \"" + key
                        + "\"; the upload may not have completed.");
            }
            if (!verified.contains(key)) {
                verified.add(key);
            }
        }
        return verified;
    }

    private void recordPhotos(InspectionEventSubject subject, String type, List<String> before,
                              List<String> after, String note) {
        InspectionEventChanges changes = InspectionEventChanges.none()
                .field("photos", String.join(", ", before), String.join(", ", after));
        if (!changes.isEmpty()) {
            events.record(subject, type, changes.before(), changes.after(), note);
        }
    }

    private static String photoFolder(Inspection inspection) {
        return PHOTO_FOLDER + "/" + inspection.getOrganization().getId() + "/" + inspection.getId();
    }

    /** The filename as a key segment: no path separators, no traversal, nothing a URL must escape. */
    private static String safeFilename(String filename) {
        String name = filename.replaceAll("[^A-Za-z0-9._-]", "_").replaceAll("\\.{2,}", ".");
        return name.length() > 120 ? name.substring(name.length() - 120) : name;
    }

    private FileStorageService storage() {
        FileStorageService storage = fileStorage.getIfAvailable();
        if (storage == null) {
            throw new IllegalStateException("File storage is not configured");
        }
        return storage;
    }

    /**
     * A display URL for each stored photo reference, in order, or null where the reference does
     * not name an object in our bucket. Signing is local, so this costs no call to storage.
     */
    private List<String> photoUrls(List<String> photos) {
        FileStorageService storage = fileStorage.getIfAvailable();
        if (photos == null || photos.isEmpty() || storage == null) {
            return List.of();
        }
        List<String> urls = new ArrayList<>(photos.size());
        for (String photo : photos) {
            urls.add(storage.keyForStoredReference(photo)
                    .map(key -> storage.generateDownloadUrl(key, PHOTO_VIEW_EXPIRY))
                    .orElse(null));
        }
        return urls;
    }

    /**
     * Refuses a save made from a copy older than the stored inspection. A null version is a
     * client that predates the check and passes.
     */
    private static void requireCurrentVersion(Inspection inspection, Long sent) {
        if (sent != null && !sent.equals(inspection.getVersion())) {
            throw new InspectionVersionConflictException(inspection.getId(),
                    inspection.getInspectionNumber(), sent, inspection.getVersion());
        }
    }

    /**
     * Saves the inspection and moves its version even when only its check items or defects
     * changed. Those are an inverse collection, so editing them leaves the parent clean and
     * {@code @Version} would not move on its own; the pessimistic increment issues the version
     * update at once, guarded on the version read, so a save that raced another lands as 409
     * rather than as a silent overwrite.
     */
    private Inspection saveBumpingVersion(Inspection inspection) {
        Long read = inspection.getVersion();
        try {
            entityManager.lock(inspection, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
            return inspectionRepo.saveAndFlush(inspection);
        } catch (OptimisticLockException | ObjectOptimisticLockingFailureException e) {
            throw new InspectionVersionConflictException(inspection.getId(),
                    inspection.getInspectionNumber(), read, null);
        }
    }

    private static void recountCheckPoints(Inspection inspection) {
        int passed = 0;
        int failed = 0;
        for (InspectionCheckItem c : inspection.getCheckItems()) {
            if (c.getStatus() == CheckItemStatus.PASSED) {
                passed++;
            } else if (c.getStatus() == CheckItemStatus.FAILED) {
                failed++;
            }
        }
        inspection.setPassedCheckPoints(passed);
        inspection.setFailedCheckPoints(failed);
    }

    private static String blankToNull(String value) {
        return value.isBlank() ? null : value;
    }

    /** The same events the full update records for a check point that changed. */
    private void recordCheckItemChange(CheckItemSnapshot old, InspectionCheckItem item) {
        InspectionEventChanges result = InspectionEventChanges.none()
                .field("status", old.status(), item.getStatus())
                .field("measurement", old.measurement(), item.getMeasurement())
                .field("deviation", old.deviation(), item.getDeviation());
        if (!result.isEmpty()) {
            events.record(InspectionEventSubject.checkItem(item),
                    InspectionEventType.CHECK_ITEM_RESULT_RECORDED,
                    result.before(), result.after(), item.getCheckPoint());
        }
        InspectionEventChanges remarks = InspectionEventChanges.none()
                .field("remarks", old.remarks(), item.getRemarks());
        if (!remarks.isEmpty()) {
            events.record(InspectionEventSubject.checkItem(item),
                    InspectionEventType.CHECK_ITEM_REMARKS_RECORDED,
                    remarks.before(), remarks.after(), item.getCheckPoint());
        }
    }

    private void recordCreation(Inspection saved) {
        InspectionEventSubject subject = InspectionEventSubject.inspection(saved);
        events.record(subject, InspectionEventType.INSPECTION_CREATED, null,
                InspectionEventChanges.none()
                        .field("inspectionNumber", null, saved.getInspectionNumber())
                        .field("title", null, saved.getTitle())
                        .field("type", null, saved.getType())
                        .field("category", null, saved.getCategory())
                        .field("trade", null, tradeCode(saved))
                        .field("status", null, saved.getStatus())
                        .field("projectId", null, saved.getProjectId())
                        .field("inspectorId", null, saved.getInspectorId())
                        .field("scheduledDate", null, saved.getScheduledDate())
                        .after(),
                null);
        for (InspectionCheckItem item : saved.getCheckItems()) {
            if (item.getStatus() != CheckItemStatus.PENDING) {
                events.record(InspectionEventSubject.checkItem(item),
                        InspectionEventType.CHECK_ITEM_RESULT_RECORDED, null,
                        checkItemResult(item).after(), item.getCheckPoint());
            }
        }
        for (InspectionDefect defect : saved.getDefects()) {
            events.record(InspectionEventSubject.defect(defect), InspectionEventType.DEFECT_CREATED,
                    null, defectFields(null, defect).after(), defect.getDescription());
        }
    }

    /**
     * Turns the difference between the inspection as loaded and as saved into events: one for
     * the status when it moved (cancellation named as such), one for the result, one for the
     * rest of the header, and one per check point or defect that changed.
     *
     * <p>Check points and defects are replaced wholesale on update, so they are paired by
     * position: the row that was at line {@code n} before against the one at line {@code n}
     * after. The event's subject is the new row, which is the one a reader can open.
     */
    private void recordUpdate(InspectionSnapshot before, Inspection saved) {
        InspectionEventSubject subject = InspectionEventSubject.inspection(saved);
        if (before.status() != saved.getStatus()) {
            String type = saved.getStatus() == InspectionStatus.CANCELLED
                    ? InspectionEventType.INSPECTION_CANCELLED
                    : InspectionEventType.INSPECTION_STATUS_CHANGED;
            events.record(subject, type,
                    Map.of("status", InspectionEventChanges.json(before.status())),
                    Map.of("status", InspectionEventChanges.json(saved.getStatus())), null);
        }
        if (before.result() != saved.getResult()) {
            InspectionEventChanges result = InspectionEventChanges.none()
                    .field("result", before.result(), saved.getResult());
            events.record(subject, InspectionEventType.INSPECTION_RESULT_RECORDED,
                    result.before(), result.after(), null);
        }
        InspectionEventChanges header = InspectionEventChanges.none()
                .field("title", before.title(), saved.getTitle())
                .field("type", before.type(), saved.getType())
                .field("category", before.category(), saved.getCategory())
                .field("trade", before.trade(), tradeCode(saved))
                .field("location", before.location(), saved.getLocation())
                .field("areaInspected", before.areaInspected(), saved.getAreaInspected())
                .field("drawingReference", before.drawingReference(), saved.getDrawingReference())
                .field("scheduledDate", before.scheduledDate(), saved.getScheduledDate())
                .field("scheduledTime", before.scheduledTime(), saved.getScheduledTime())
                .field("actualStartTime", before.actualStartTime(), saved.getActualStartTime())
                .field("actualEndTime", before.actualEndTime(), saved.getActualEndTime())
                .field("duration", before.duration(), saved.getDuration())
                .field("inspectorId", before.inspectorId(), saved.getInspectorId())
                .field("contractorId", before.contractorId(), saved.getContractorId())
                .field("clientRepresentative", before.clientRepresentative(), saved.getClientRepresentative())
                .field("attendees", String.join(", ", before.attendees()), String.join(", ", saved.getAttendees()))
                .field("weatherConditions", before.weatherConditions(), saved.getWeatherConditions())
                .field("temperature", before.temperature(), saved.getTemperature());
        if (!header.isEmpty()) {
            events.record(subject, InspectionEventType.INSPECTION_UPDATED,
                    header.before(), header.after(), null);
        }
        observations.reviewSuggestedInspection(saved, before.status(), header);

        List<InspectionCheckItem> items = saved.getCheckItems();
        for (int i = 0; i < items.size(); i++) {
            InspectionCheckItem item = items.get(i);
            CheckItemSnapshot old = i < before.checkItems().size() ? before.checkItems().get(i) : null;
            if (old == null) {
                if (item.getStatus() != CheckItemStatus.PENDING) {
                    events.record(InspectionEventSubject.checkItem(item),
                            InspectionEventType.CHECK_ITEM_RESULT_RECORDED, null,
                            checkItemResult(item).after(), item.getCheckPoint());
                }
                continue;
            }
            recordCheckItemChange(old, item);
        }

        List<InspectionDefect> defects = saved.getDefects();
        for (int i = 0; i < defects.size(); i++) {
            InspectionDefect defect = defects.get(i);
            DefectSnapshot old = i < before.defects().size() ? before.defects().get(i) : null;
            if (old == null) {
                events.record(InspectionEventSubject.defect(defect), InspectionEventType.DEFECT_CREATED,
                        null, defectFields(null, defect).after(), defect.getDescription());
                continue;
            }
            if (old.status() != defect.getStatus()) {
                InspectionEventChanges status = InspectionEventChanges.none()
                        .field("status", old.status(), defect.getStatus())
                        .field("resolvedDate", old.resolvedDate(), defect.getResolvedDate());
                events.record(InspectionEventSubject.defect(defect),
                        InspectionEventType.DEFECT_STATUS_CHANGED,
                        status.before(), status.after(), defect.getDescription());
            }
            InspectionEventChanges fields = defectFields(old, defect);
            if (!fields.isEmpty()) {
                events.record(InspectionEventSubject.defect(defect), InspectionEventType.DEFECT_UPDATED,
                        fields.before(), fields.after(), defect.getDescription());
            }
        }
    }

    private static InspectionEventChanges checkItemResult(InspectionCheckItem item) {
        return InspectionEventChanges.none()
                .field("status", null, item.getStatus())
                .field("measurement", null, item.getMeasurement())
                .field("deviation", null, item.getDeviation());
    }

    /** The defect's descriptive fields; with {@code old} null, every one is a creation value. */
    private static InspectionEventChanges defectFields(DefectSnapshot old, InspectionDefect defect) {
        return InspectionEventChanges.none()
                .field("category", old == null ? null : old.category(), defect.getCategory())
                .field("description", old == null ? null : old.description(), defect.getDescription())
                .field("severity", old == null ? null : old.severity(), defect.getSeverity())
                .field("location", old == null ? null : old.location(), defect.getLocation())
                .field("correctiveAction", old == null ? null : old.correctiveAction(), defect.getCorrectiveAction())
                .field("responsibleParty", old == null ? null : old.responsibleParty(), defect.getResponsibleParty())
                .field("targetDate", old == null ? null : old.targetDate(), defect.getTargetDate())
                .field("status", old == null ? null : old.status(), old == null ? defect.getStatus() : old.status());
    }

    /** The inspection as loaded, held apart from the entity the update then rewrites in place. */
    private record InspectionSnapshot(String title, InspectionType type, InspectionCategory category,
                                      String trade, InspectionStatus status, InspectionResult result,
                                      String location, String areaInspected, String drawingReference,
                                      LocalDate scheduledDate, String scheduledTime,
                                      LocalDateTime actualStartTime, LocalDateTime actualEndTime,
                                      Integer duration, Long inspectorId, Long contractorId,
                                      String clientRepresentative, List<String> attendees,
                                      String weatherConditions, String temperature,
                                      List<CheckItemSnapshot> checkItems, List<DefectSnapshot> defects) {
        static InspectionSnapshot of(Inspection i) {
            return new InspectionSnapshot(i.getTitle(), i.getType(), i.getCategory(), tradeCode(i),
                    i.getStatus(), i.getResult(), i.getLocation(), i.getAreaInspected(),
                    i.getDrawingReference(), i.getScheduledDate(), i.getScheduledTime(),
                    i.getActualStartTime(), i.getActualEndTime(), i.getDuration(),
                    i.getInspectorId(), i.getContractorId(), i.getClientRepresentative(),
                    List.copyOf(i.getAttendees()), i.getWeatherConditions(), i.getTemperature(),
                    i.getCheckItems().stream().map(CheckItemSnapshot::of).toList(),
                    i.getDefects().stream().map(DefectSnapshot::of).toList());
        }
    }

    private record CheckItemSnapshot(CheckItemStatus status, String remarks, String measurement,
                                     BigDecimal deviation) {
        static CheckItemSnapshot of(InspectionCheckItem c) {
            return new CheckItemSnapshot(c.getStatus(), c.getRemarks(), c.getMeasurement(), c.getDeviation());
        }
    }

    private record DefectSnapshot(String category, String description, DefectSeverity severity,
                                  String location, String correctiveAction, String responsibleParty,
                                  LocalDate targetDate, DefectStatus status, LocalDate resolvedDate) {
        static DefectSnapshot of(InspectionDefect d) {
            return new DefectSnapshot(d.getCategory(), d.getDescription(), d.getSeverity(), d.getLocation(),
                    d.getCorrectiveAction(), d.getResponsibleParty(), d.getTargetDate(), d.getStatus(),
                    d.getResolvedDate());
        }
    }

    /**
     * Refuses a status move that is not part of the lifecycle.
     *
     * <p>{@link #update} is the only place the status is written after creation. It
     * used to be taken from the payload as given, so an inspection could go from
     * cancelled back to passed, or from passed to scheduled, and the record would
     * then show a conclusion that was never reached. The graph in
     * {@link InspectionStatus#canTransitionTo} is deliberately permissive about how
     * an inspection is concluded, because work is often carried out and recorded
     * afterwards; what it refuses is coming back out of a conclusion. Whether the
     * move is also a submission, and so subject to the checklist gate, is
     * {@link InspectionStatus#submitsTo}.
     *
     * <p>A payload that repeats the stored status passes, which is the normal case:
     * the web client sends the whole record back on every save.
     *
     * @param inspection The inspection being updated.
     * @param target     The status the request asks for.
     * @throws InvalidRequestException if the move is not part of the lifecycle.
     */
    private static void requireLifecycleMove(Inspection inspection, InspectionStatus target) {
        InspectionStatus current = inspection.getStatus();
        if (!current.canTransitionTo(target)) {
            throw new InvalidRequestException(
                    "Inspection " + inspection.getInspectionNumber() + " is " + current.getValue()
                            + " and cannot move to " + target.getValue() + ". From "
                            + current.getValue() + " it may move to " + allowedFrom(current) + ".");
        }
    }

    private static String allowedFrom(InspectionStatus current) {
        if (current.allowedNext().isEmpty()) {
            return "nothing: this is where the inspection ends";
        }
        return String.join(", ",
                current.allowedNext().stream().map(InspectionStatus::getValue).toList());
    }

    /**
     * Rejects an update that would move an inspection to another project. A payload
     * that omits the project, or repeats the one already stored, passes: the web
     * client sends the whole record back on every save, so the stored id arriving
     * unchanged is the normal case rather than an attempt to reassign. Only a
     * genuinely different id is refused.
     *
     * @param inspection The inspection being replaced.
     * @param projectId  The project id carried by the request, possibly null.
     * @throws InvalidRequestException if the two disagree.
     */
    private void requireSameProject(Inspection inspection, Long projectId) {
        if (projectId == null || projectId.equals(inspection.getProjectId())) {
            return;
        }
        throw new InvalidRequestException(
                "Inspection " + inspection.getInspectionNumber() + " belongs to project "
                        + inspection.getProjectId() + " and cannot be moved to project "
                        + projectId + ". The project is fixed when the inspection is created.");
    }

    /**
     * Rebuilds the check items and defects from the request and derives the four
     * summary counts: total check points is the number of check items, passed and
     * failed are counted from their statuses, and defects found is the number of
     * defects. A not-done check point counts as neither passed nor failed; that it
     * carries the remark which makes it an answer is checked by the caller before
     * anything is rebuilt.
     */
    private void applyChildrenAndCounts(Inspection inspection,
                                        List<InspectionCheckItemRequest> checkItemReqs,
                                        List<InspectionDefectRequest> defectReqs) {
        int passed = 0;
        int failed = 0;

        if (checkItemReqs != null) {
            for (InspectionCheckItemRequest cr : checkItemReqs) {
                InspectionCheckItem item = new InspectionCheckItem();
                item.setCategory(cr.category());
                item.setCheckPoint(cr.checkPoint());
                item.setSpecification(cr.specification());
                item.setStatus(cr.status());
                item.setRemarks(cr.remarks());
                item.setPhotosRequired(cr.photosRequired());
                replaceAll(item.getPhotos(), cr.photos());
                item.setMeasurement(cr.measurement());
                item.setExpectedValue(cr.expectedValue());
                item.setAcceptanceCriterion(cr.acceptanceCriterion());
                item.setTolerance(cr.tolerance());
                item.setDeviation(MeasurementDeviation.of(cr.measurement(), cr.expectedValue()));
                item.setBimElementGuid(cr.bimElementGuid());
                item.setSpatialNodeId(resolveChildSpatialNode(inspection, cr.spatialNodeId(), "check point"));
                item.setPriority(cr.priority() != null ? cr.priority() : "medium");
                inspection.addCheckItem(item);

                if (cr.status() == CheckItemStatus.PASSED) {
                    passed++;
                } else if (cr.status() == CheckItemStatus.FAILED) {
                    failed++;
                }
            }
        }

        int defectCount = 0;
        if (defectReqs != null) {
            for (InspectionDefectRequest dr : defectReqs) {
                InspectionDefect defect = new InspectionDefect();
                defect.setCategory(dr.category());
                defect.setDescription(dr.description());
                defect.setSeverity(dr.severity());
                defect.setLocation(dr.location());
                defect.setSpatialNodeId(resolveChildSpatialNode(inspection, dr.spatialNodeId(), "defect"));
                replaceAll(defect.getPhotos(), dr.photos());
                defect.setCorrectiveAction(dr.correctiveAction());
                defect.setResponsibleParty(dr.responsibleParty());
                defect.setTargetDate(dr.targetDate());
                defect.setStatus(dr.status() != null ? dr.status() : DefectStatus.OPEN);
                defect.setResolvedDate(dr.resolvedDate());
                inspection.addDefect(defect);
                defectCount++;
            }
        }

        inspection.setTotalCheckPoints(checkItemReqs != null ? checkItemReqs.size() : 0);
        inspection.setPassedCheckPoints(passed);
        inspection.setFailedCheckPoints(failed);
        inspection.setDefectsFound(defectCount);
    }

    /**
     * The site-structure node an inspection may point at: any level, in the inspection's
     * project, not archived. A reference the inspection already holds is kept as it is even
     * if the node was archived since, so an old inspection stays editable; only a new or
     * changed reference is checked. Null clears the reference and leaves the free text as
     * the only location.
     */
    private UUID resolveSpatialNode(Long projectId, UUID requested, UUID current) {
        if (requested == null || requested.equals(current)) {
            return requested;
        }
        if (projectId == null) {
            throw new InvalidRequestException("A spatial node needs the inspection to be against a project");
        }
        return spatialNodeService.requireUsableNode(projectId, requested).getId();
    }

    /**
     * A defect or check point should sit on a zone or an element. A coarser node is accepted
     * with a warning rather than refused, so a site with a building-only tree is not blocked.
     */
    private UUID resolveChildSpatialNode(Inspection inspection, UUID requested, String what) {
        if (requested == null) {
            return null;
        }
        if (inspection.getProjectId() == null) {
            throw new InvalidRequestException("A spatial node on a " + what + " needs the inspection to be against a project");
        }
        SpatialNode node = spatialNodeService.requireUsableNode(inspection.getProjectId(), requested);
        if (node.getLevel().depth() < SpatialLevel.ZONE.depth()) {
            log.warn("Inspection {} {} placed on {} {} rather than a zone or element",
                    inspection.getInspectionNumber(), what, node.getLevel(), node.getCode());
        }
        return node.getId();
    }

    /**
     * Fills the breadcrumbs on an inspection and its children from one batch lookup, and the
     * project's name on each defect from one more, so a defect says which project it belongs
     * to without the reader joining it back to the inspection.
     */
    private InspectionDto withSpatialPaths(InspectionDto dto) {
        if (dto == null) {
            return null;
        }
        List<InspectionCheckItemDto> checkItems = dto.checkItems() == null ? List.of() : dto.checkItems();
        List<InspectionDefectDto> defectDtos = dto.defects() == null ? List.of() : dto.defects();
        List<UUID> ids = new ArrayList<>();
        ids.add(dto.spatialNodeId());
        checkItems.forEach(c -> ids.add(c.spatialNodeId()));
        defectDtos.forEach(d -> ids.add(d.spatialNodeId()));
        Map<UUID, List<SpatialPathSegment>> paths = spatialNodeService.pathsOf(ids);
        List<InspectionCheckItemDto> items = checkItems.stream()
                .map(c -> c.withSpatialPath(pathFor(paths, c.spatialNodeId())).withPhotoUrls(photoUrls(c.photos())))
                .toList();
        String projectName = defectDtos.isEmpty() || dto.projectId() == null ? null
                : projectRepository.findNamesByIds(List.of(dto.projectId())).stream()
                        .map(ProjectName::projectName)
                        .findFirst()
                        .orElse(null);
        List<InspectionDefectDto> defects = defectDtos.stream()
                .map(d -> d.withSpatialPath(pathFor(paths, d.spatialNodeId())).withProjectName(projectName)
                        .withPhotoUrls(photoUrls(d.photos())))
                .toList();
        return dto.withChildren(items, defects).withSpatialPath(pathFor(paths, dto.spatialNodeId()));
    }

    private static List<SpatialPathSegment> pathFor(Map<UUID, List<SpatialPathSegment>> paths, UUID nodeId) {
        if (nodeId == null) {
            return List.of();
        }
        return paths.getOrDefault(nodeId, List.of());
    }

    /**
     * The category to store: the one the caller stated, or the one derived from the
     * inspection type when the request leaves it out. Keeping the fallback here means
     * a client that has not yet been updated for the taxonomy still produces rows in
     * the right bucket.
     */
    private static InspectionCategory categoryFor(InspectionCategory requested, InspectionType type) {
        return requested != null ? requested : InspectionCategory.defaultFor(type);
    }

    /**
     * Starts a new inspection from the organization's checklist for its trade, when
     * the caller supplied no check points of their own.
     *
     * <p>An explicit list always wins. A client that sends its own check points has
     * said what this inspection covers, and a template is a default, not an override:
     * silently appending template rows to a hand-built checklist would double up every
     * check point on the re-inspection of a failed item. The template is therefore
     * consulted only for an inspection that would otherwise start empty, which is the
     * normal case for one scheduled against a trade.
     *
     * <p>The counts are recomputed here rather than left to
     * {@link #applyChildrenAndCounts}, because the instantiated items are only known
     * after it has run. Instantiated items are all {@code PENDING}, so only the total
     * moves; passed and failed stay at zero until the inspection is carried out.
     */
    /** The trade slug as the wire and the event log carry it: the org row's code. */
    private static String tradeCode(Inspection inspection) {
        return inspection.getTradeRef() == null ? null : inspection.getTradeRef().getCode();
    }

    private void instantiateTemplateIfEmpty(Inspection inspection) {
        if (!inspection.getCheckItems().isEmpty()) {
            return;
        }
        List<InspectionCheckItem> instantiated =
                checklistTemplateService.instantiateFor(inspection.getTradeRef());
        if (instantiated.isEmpty()) {
            return;
        }
        instantiated.forEach(inspection::addCheckItem);
        inspection.setTotalCheckPoints(instantiated.size());
        log.info("Instantiated {} check points from the {} checklist template",
                instantiated.size(), inspection.getTradeRef().getCode());
    }

    /**
     * Replaces the contents of a managed collection in place rather than swapping
     * the reference, which keeps Hibernate's element-collection tracking intact.
     */
    private static void replaceAll(List<String> target, List<String> source) {
        target.clear();
        if (source != null) {
            target.addAll(source);
        }
    }
}
