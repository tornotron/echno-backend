package org.tornotron.echno_backend.asset;

import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.common.service.CurrentEmployeeService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.TreeMap;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.AbstractQuery;
import jakarta.persistence.Tuple;
import org.tornotron.echno_backend.common.stats.SpecificationAggregates;
import org.tornotron.echno_backend.asset.dto.AssetStatsDto;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.asset.dto.AssetCreationDto;
import org.tornotron.echno_backend.asset.dto.AssetDto;
import org.tornotron.echno_backend.asset.dto.AssetMovementCreationDto;
import org.tornotron.echno_backend.asset.dto.AssetMovementDto;
import org.tornotron.echno_backend.asset.dto.AssetPlacementSpanDto;
import org.tornotron.echno_backend.asset.mapper.AssetMapper;
import org.tornotron.echno_backend.asset.mapper.AssetMovementMapper;
import org.tornotron.echno_backend.common.entity.AttachmentDto;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.common.service.AttachmentService;
import org.tornotron.echno_backend.modules.access.api.AccessFilter;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;
import org.tornotron.echno_backend.modules.access.api.RecordFacts;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.project.ProjectRepository;
import org.tornotron.echno_backend.siteTransferItem.SiteTransferItem;
import org.tornotron.echno_backend.siteTransferItem.SiteTransferItemRepository;
import org.tornotron.echno_backend.storageLocation.StorageLocation;
import org.tornotron.echno_backend.storageLocation.StorageLocationRepository;
import org.tornotron.echno_backend.user.UserContextService;
import org.tornotron.echno_backend.vendor.Vendor;
import org.tornotron.echno_backend.vendor.VendorRepository;

import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;
import org.tornotron.echno_backend.common.entity.Attachment;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Autowired;
import org.tornotron.echno_backend.common.time.SiteClock;
import org.tornotron.echno_backend.common.time.SiteClockConfiguration;


@Service
public class AssetService {

    /**
     * Reason recorded when an asset's placement changes through the create or the update
     * endpoint rather than through the movements endpoint. It says where the entry came from
     * instead of inventing a reason for a movement nobody explained, and the caller can supply
     * a real one in {@code movementReason}.
     */
    static final String EDIT_REASON = "Recorded from an asset edit";

    /** Reason recorded on the opening entry an asset gets when it is first registered. */
    static final String REGISTRATION_REASON = "Asset registered";

    /**
     * Most ledger entries the placement history reads. An asset that has moved more than this
     * is far past the point where a screen would show every stretch; the movements endpoint is
     * paginated and answers that case.
     */
    static final int MAX_HISTORY_ENTRIES = 500;

    private final AssetRepository assetRepository;
    private final AssetMapper assetMapper;
    private final TenantEntityHelper tenantEntityHelper;
    private final VendorRepository vendorRepository;
    private final StorageLocationRepository storageLocationRepository;
    private final ProjectRepository projectRepository;
    private final AssetMovementRepository assetMovementRepository;
    private final AssetMovementMapper assetMovementMapper;
    private final UserContextService userContextService;
    private final AttachmentService attachmentService;
    private final SiteTransferItemRepository siteTransferItemRepository;
    private final AssetAccess assetAccess;

    /** "Today" is a site date, so it is read in the sites' zone (#1109). */
    private Clock siteClock = SiteClockConfiguration.defaultClock();

    // Optional so a test context that imports this class alone keeps the default site zone.
    @Autowired(required = false)
    void setSiteClock(@SiteClock Clock siteClock) {
        this.siteClock = siteClock;
    }

    @PersistenceContext
    private EntityManager entityManager;

    private CurrentEmployeeService currentEmployeeService;

    @Autowired
    void setCurrentEmployeeService(CurrentEmployeeService currentEmployeeService) {
        this.currentEmployeeService = currentEmployeeService;
    }

    public AssetService(AssetRepository assetRepository,
                        AssetMapper assetMapper,
                        TenantEntityHelper tenantEntityHelper,
                        VendorRepository vendorRepository,
                        StorageLocationRepository storageLocationRepository,
                        ProjectRepository projectRepository,
                        AssetMovementRepository assetMovementRepository,
                        AssetMovementMapper assetMovementMapper,
                        UserContextService userContextService,
                        AttachmentService attachmentService,
                        SiteTransferItemRepository siteTransferItemRepository,
                        AssetAccess assetAccess) {
        this.assetRepository = assetRepository;
        this.assetMapper = assetMapper;
        this.tenantEntityHelper = tenantEntityHelper;
        this.vendorRepository = vendorRepository;
        this.storageLocationRepository = storageLocationRepository;
        this.projectRepository = projectRepository;
        this.assetMovementRepository = assetMovementRepository;
        this.assetMovementMapper = assetMovementMapper;
        this.userContextService = userContextService;
        this.attachmentService = attachmentService;
        this.siteTransferItemRepository = siteTransferItemRepository;
        this.assetAccess = assetAccess;
    }

    /**
     * Registers an asset and opens its movement ledger.
     *
     * <p>The placement the payload names is not written straight onto the asset. It goes
     * through {@link #applyPlacement}, which appends the opening {@code REGISTRATION} entry and
     * sets the asset's placement columns from it, so an asset has a history from the moment it
     * exists rather than from the first time somebody happens to move it.
     */
    @Transactional
    public AssetDto createAsset(AssetCreationDto creationDto) {
        Asset asset = new Asset();
        applyFields(asset, creationDto);
        asset.setOrganization(tenantEntityHelper.resolveCurrentOrganization());
        Asset saved = assetRepository.save(asset);

        applyPlacement(saved,
                resolveAssignedProject(saved, creationDto),
                resolveLocation(creationDto.getLocationId()),
                creationDto.getAssignedToId(),
                creationDto.getAssignedTo(),
                reasonOrDefault(creationDto.getMovementReason(), REGISTRATION_REASON),
                creationDto.getMovedAt(),
                null, null, null, null,
                true);
        // Checked on the asset as registered, so nobody registers one where they may not, and the
        // refusal rolls the whole registration back.
        assetAccess.require(AccessPermission.CREATE, AssetAccess.facts(saved));

        return toDto(assetRepository.save(saved));
    }

    @Transactional(readOnly = true)
    public AssetDto getAssetById(Long id) {
        return toDto(requireAsset(id, AccessPermission.READ));
    }


    @Transactional(readOnly = true)
    public Page<AssetDto> getAllAssets(int pageNo, int pageSize) {
        Pageable pageable = PageRequest.of(pageNo, pageSize, Sort.by(Sort.Direction.DESC, "createdAt"));
        AccessFilter visible = assetAccess.filter(AccessPermission.READ);
        if (visible.isEmpty()) {
            return Page.empty(pageable);
        }
        Page<Asset> assets = visible.everything()
                ? assetRepository.findAll(pageable)
                : assetRepository.findAll(AssetAccess.admittedBy(visible), pageable);
        Page<AssetDto> page = assets.map(assetMapper::toDto);
        markInTransit(page.getContent());
        return page;
    }

    /**
     * Updates an asset, recording any change of placement as a movement.
     *
     * <p>The asset form sends the whole object, so an edit can move the asset as a side effect.
     * Rather than refuse that and break the screen, the change goes through the same
     * {@link #applyPlacement} the movements endpoint uses, so the ledger cannot fall behind the
     * asset. The entry says it came from an edit unless the payload gives a real reason.
     */
    @Transactional
    public AssetDto updateAsset(Long id, AssetCreationDto creationDto) {
        Asset asset = requireAsset(id, AccessPermission.EDIT);
        applyFields(asset, creationDto);

        applyPlacement(asset,
                resolveAssignedProject(asset, creationDto),
                resolveLocation(creationDto.getLocationId()),
                creationDto.getAssignedToId(),
                creationDto.getAssignedTo(),
                reasonOrDefault(creationDto.getMovementReason(), EDIT_REASON),
                creationDto.getMovedAt(),
                null, null, null, null,
                false);
        // An edit can move the asset, and must not move it out of what the caller may edit.
        assetAccess.require(AccessPermission.EDIT, AssetAccess.facts(asset));

        return toDto(assetRepository.save(asset));
    }

    /**
     * Deletes an asset that has no recorded history.
     *
     * <p>An asset that has moved cannot be deleted. Its ledger is the record of where a machine
     * was, and deleting the asset would take that with it; the same reasoning that stops a
     * posted stock adjustment being deleted rather than corrected. Retire the asset by setting
     * its status instead.
     *
     * @throws InvalidRequestException if the asset carries ledger entries.
     */
    @Transactional
    public void deleteAsset(Long id) {
        Asset asset = requireAsset(id, AccessPermission.DELETE);
        long movements = assetMovementRepository
                .countByAsset_IdAndOrganization_Id(id, TenantContext.getCurrentOrgId());
        if (movements > 0) {
            throw new InvalidRequestException("Asset with ID " + id + " has " + movements
                    + " recorded movements and cannot be deleted, because deleting it would take the"
                    + " record of where the machine has been with it. Set its status to retired instead.");
        }
        assetRepository.delete(asset);
    }

    /**
     * Moves an asset and appends the entry that explains the move.
     *
     * <p>This is the only path that exists purely to change where an asset is, and the reason is
     * mandatory on it. Setting {@code correctsMovementId} records the entry as a
     * {@code CORRECTION} of an earlier one: the wrong entry stays where it is and this one
     * supersedes it, in the same shape as a posted stock adjustment, which is corrected by
     * raising a further adjustment rather than by editing the one that was wrong.
     *
     * @throws ResourceNotFoundException if the asset, project, location or corrected entry names nothing in this organization.
     * @throws InvalidRequestException if the movement is dated in the future, or leaves the asset exactly where it already was without being a correction.
     */
    @Transactional
    public AssetMovementDto recordMovement(Long assetId, AssetMovementCreationDto dto) {
        Asset asset = requireAsset(assetId, AccessPermission.CREATE);

        Long corrects = dto.getCorrectsMovementId();
        if (corrects != null) {
            AssetMovement corrected = assetMovementRepository
                    .findByIdAndOrganization_Id(corrects, TenantContext.getCurrentOrgId())
                    .orElseThrow(() -> new ResourceNotFoundException("Asset movement with ID " + corrects
                            + " was not found in this organization"));
            if (!Objects.equals(corrected.getAsset().getId(), assetId)) {
                throw new InvalidRequestException("Asset movement with ID " + corrects
                        + " belongs to a different asset, so it cannot be corrected on asset with ID " + assetId);
            }
        }

        AssetMovement movement = applyPlacement(asset,
                resolveProject(dto.getToProjectId()),
                resolveLocation(dto.getToLocationId()),
                dto.getToAssignedToId(),
                dto.getToAssignedTo(),
                dto.getReason(),
                dto.getMovedAt(),
                dto.getNotes(),
                dto.getReferenceNumber(),
                corrects,
                null,
                false);

        if (movement == null) {
            throw new InvalidRequestException("Asset with ID " + assetId
                    + " is already on that project, at that location and with that custodian, so"
                    + " there is no movement to record. Send correctsMovementId to restate an"
                    + " earlier entry instead.");
        }
        // The asset's new placement must still be one the caller may record movements on.
        assetAccess.require(AccessPermission.CREATE, AssetAccess.facts(asset));

        assetRepository.save(asset);
        return assetMovementMapper.toDto(movement);
    }

    /** One page of an asset's ledger, newest entry first. */
    @Transactional(readOnly = true)
    public Page<AssetMovementDto> getMovements(Long assetId, int pageNo, int pageSize) {
        requireAsset(assetId, AccessPermission.READ);
        return assetMovementRepository
                .findByAsset_IdAndOrganization_IdOrderByMovedAtDescIdDesc(
                        assetId, TenantContext.getCurrentOrgId(), PageRequest.of(pageNo, pageSize))
                .map(assetMovementMapper::toDto);
    }

    /**
     * How long the asset spent in each place, worked out from consecutive ledger entries.
     *
     * <p>Each entry opens a placement that runs until the next entry, or until now for the one
     * the asset is in. That is what answers "14 days at Central Yard, 45 days at Silver Oak"
     * without storing a second copy of anything: the durations are read off the ledger, so they
     * cannot drift from it.
     *
     * <p>A {@code CORRECTION} closes the placement before it exactly as any other entry does.
     * The superseded stretch stays visible with the length it was recorded as having, which is
     * the point of an append-only ledger: what was believed at the time is still legible.
     */
    @Transactional(readOnly = true)
    public Page<AssetPlacementSpanDto> getPlacementHistory(Long assetId) {
        requireAsset(assetId, AccessPermission.READ);
        Page<AssetMovement> page = assetMovementRepository
                .findByAsset_IdAndOrganization_IdOrderByMovedAtDescIdDesc(
                        assetId, TenantContext.getCurrentOrgId(),
                        PageRequest.of(0, MAX_HISTORY_ENTRIES));
        // Read newest-first so the cap drops the oldest entries, then turn it back into
        // chronological order to build the spans. Capping the oldest end instead would leave
        // whichever entry the cap stopped at looking like the placement the asset is still in.
        List<AssetMovement> movements = new ArrayList<>(page.getContent());
        Collections.reverse(movements);

        LocalDateTime now = LocalDateTime.now();
        List<AssetPlacementSpanDto> spans = new ArrayList<>(movements.size());
        for (int i = 0; i < movements.size(); i++) {
            AssetMovement movement = movements.get(i);
            boolean last = i == movements.size() - 1;
            LocalDateTime end = last ? null : movements.get(i + 1).getMovedAt();

            AssetPlacementSpanDto span = new AssetPlacementSpanDto();
            span.setMovementId(movement.getId());
            span.setProjectId(movement.getToProject() != null ? movement.getToProject().getId() : null);
            span.setProjectName(movement.getToProjectName());
            span.setLocationId(movement.getToLocation() != null ? movement.getToLocation().getId() : null);
            span.setLocationName(movement.getToLocationName());
            span.setAssignedToId(movement.getToAssignedToId());
            span.setAssignedTo(movement.getToAssignedTo());
            span.setFrom(movement.getMovedAt());
            span.setTo(end);
            span.setCurrent(last);
            span.setReason(movement.getReason());
            span.setReferenceNumber(movement.getReferenceNumber());
            span.setSiteTransferId(movement.getSiteTransferId());
            span.setDays(Duration.between(movement.getMovedAt(), end != null ? end : now).toDays());
            spans.add(span);
        }
        // The total is the whole ledger, not the window, so a capped read says so in its headers
        // rather than reading as a complete history that happens to be short.
        return new PageImpl<>(spans, PageRequest.of(0, MAX_HISTORY_ENTRIES), page.getTotalElements());
    }

    /**
     * The documents filed against an asset: purchase invoice, warranty, insurance, registration,
     * certifications and service records, each with its expiry where one was recorded.
     */
    @Transactional(readOnly = true)
    public List<AttachmentDto> getDocuments(Long assetId) {
        requireAsset(assetId, AccessPermission.READ);
        return attachmentService.getAttachments(AssetDocuments.ENTITY_TYPE, assetId);
    }

    /**
     * Asset documents whose expiry falls on or before the given number of days from today,
     * soonest first. Documents already expired are included, because an insurance policy that
     * lapsed last week is the case this list exists to surface.
     */
    @Transactional(readOnly = true)
    public List<AttachmentDto> getExpiringDocuments(int withinDays) {
        if (withinDays < 0) {
            throw new InvalidRequestException("withinDays must not be negative");
        }
        LocalDate cutoff = LocalDate.now(siteClock).plusDays(withinDays);
        AccessFilter visible = assetAccess.filter(AccessPermission.READ);
        if (visible.isEmpty()) {
            return List.of();
        }
        if (visible.everything()) {
            return attachmentService.getExpiringDocuments(AssetDocuments.ENTITY_TYPE, cutoff);
        }
        return attachmentService.getExpiringDocuments(AssetDocuments.ENTITY_TYPE, cutoff, onVisibleAssets(visible));
    }

    /**
     * Headline figures over the register's own access filter, so a caller who sees only some assets
     * gets figures for those, and zeros when they see none (#1130). The two document figures together
     * are what the expiring listing returns, without its cap.
     *
     * @param withinDays days ahead the expiring figure looks
     * @param mine       only the assets the caller is custodian of
     */
    @Transactional(readOnly = true)
    public AssetStatsDto getAssetStats(int withinDays, boolean mine) {
        if (withinDays < 0) {
            throw new InvalidRequestException("withinDays must not be negative");
        }
        AccessFilter visible = assetAccess.filter(AccessPermission.READ);
        Long custodian = mine ? currentEmployeeService.currentEmployee().map(Employee::getId).orElse(null) : null;
        if (visible.isEmpty() || (mine && custodian == null)) {
            return new AssetStatsDto(0, Map.of(), withinDays, 0, 0);
        }
        Specification<Asset> spec = AssetAccess.admittedBy(visible);
        if (mine) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("assignedToId"), custodian));
        }
        Map<String, Long> byStatus = new TreeMap<>();
        long total = 0;
        for (Tuple row : SpecificationAggregates.groupBy(entityManager, Asset.class, spec,
                new SpecificationAggregates.Shape<>() {
                    @Override
                    public List<Expression<?>> groups(Root<Asset> root, CriteriaBuilder cb) {
                        return List.of(root.get("status"));
                    }

                    @Override
                    public List<Expression<?>> measures(Root<Asset> root, AbstractQuery<?> query, CriteriaBuilder cb) {
                        return List.of(cb.count(root));
                    }
                })) {
            long count = SpecificationAggregates.asLong(row.get(1));
            byStatus.merge(row.get(0) == null ? "" : (String) row.get(0), count, Long::sum);
            total += count;
        }

        Specification<Attachment> among = null;
        if (mine) {
            among = (root, query, cb) -> {
                Subquery<Long> assets = query.subquery(Long.class);
                Root<Asset> asset = assets.from(Asset.class);
                assets.select(asset.get("id")).where(
                        AssetAccess.admits(asset, cb, visible), cb.equal(asset.get("assignedToId"), custodian));
                return root.get("entityId").in(assets);
            };
        } else {
            // Even for a caller who sees everything: a document can name an asset that does not exist.
            among = onVisibleAssets(visible);
        }
        LocalDate today = LocalDate.now(siteClock);
        return new AssetStatsDto(total, byStatus, withinDays,
                attachmentService.countExpiringDocuments(AssetDocuments.ENTITY_TYPE, today,
                        today.plusDays(withinDays), among),
                attachmentService.countExpiringDocuments(AssetDocuments.ENTITY_TYPE, null,
                        today.minusDays(1), among));
    }

    /** Documents filed against an asset the filter admits, decided in the query so the cap stays right. */
    static Specification<Attachment> onVisibleAssets(AccessFilter visible) {
        return (root, query, cb) -> {
            Subquery<Long> assets = query.subquery(Long.class);
            Root<Asset> asset = assets.from(Asset.class);
            assets.select(asset.get("id")).where(AssetAccess.admits(asset, cb, visible));
            return root.get("entityId").in(assets);
        };
    }

    /**
     * The one place an asset's placement changes.
     *
     * <p>Compares the placement asked for against the one the asset holds. If nothing moved, it
     * writes nothing and returns null, so an ordinary edit of an asset's serial number does not
     * litter the ledger with entries that record no movement. If something moved, it appends the
     * entry <em>and</em> sets the asset's four placement columns from that entry's "to" side, in
     * that order and in one transaction. Those columns are therefore a cache of the ledger and
     * cannot disagree with it.
     *
     * <p>The names of the project and the location are snapshotted onto the entry, because a
     * project that is renamed or deleted must not rewrite what the history says.
     *
     * @param openingEntry Whether this is the asset's first entry, which is recorded as a REGISTRATION even when it moves nothing.
     * @return The appended entry, or null when nothing moved.
     */
    private AssetMovement applyPlacement(Asset asset,
                                         Project toProject,
                                         StorageLocation toLocation,
                                         Long toAssignedToId,
                                         String toAssignedTo,
                                         String reason,
                                         LocalDateTime movedAt,
                                         String notes,
                                         String referenceNumber,
                                         Long correctsMovementId,
                                         Long siteTransferId,
                                         boolean openingEntry) {
        Project fromProject = asset.getAssignedProject();
        StorageLocation fromLocation = asset.getLocation();
        Long fromAssignedToId = asset.getAssignedToId();
        String fromAssignedTo = asset.getAssignedTo();

        boolean projectChanged = !Objects.equals(idOf(fromProject), idOf(toProject));
        boolean locationChanged = !Objects.equals(idOf(fromLocation), idOf(toLocation));
        boolean custodianChanged = !Objects.equals(fromAssignedToId, toAssignedToId)
                || !Objects.equals(fromAssignedTo, toAssignedTo);

        boolean correction = correctsMovementId != null;
        if (!projectChanged && !locationChanged && !custodianChanged && !openingEntry && !correction) {
            return null;
        }
        if (siteTransferId == null && !openingEntry) {
            requireNotInTransit(asset);
        }

        if (reason == null || reason.isBlank()) {
            throw new InvalidRequestException("The movement of asset with ID " + asset.getId()
                    + " has no reason. Every movement must say why it happened, the same way every"
                    + " stock movement does; an entry with none is what makes a ledger unexplainable.");
        }

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime when = movedAt != null ? movedAt : now;
        if (when.isAfter(now)) {
            throw new InvalidRequestException("A movement of asset with ID " + asset.getId()
                    + " cannot be dated " + when + ", which is in the future. A ledger records what"
                    + " has happened, not what is planned.");
        }
        if (siteTransferId != null) {
            // A transfer's date is the document's, and the document may have been dated before
            // the asset's last recorded entry (an asset registered this morning on a transfer
            // dated today). The entry is placed at the later of the two so the ledger stays in
            // the order things happened, which is what the asset's placement is read off.
            when = notBeforeTheLatestEntry(asset, when);
        } else {
            requireNotBeforeTheLatestEntry(asset, when);
        }

        AssetMovement movement = new AssetMovement();
        movement.setAsset(asset);
        movement.setOrganization(asset.getOrganization());
        movement.setMovementType(movementType(openingEntry, correction, projectChanged, locationChanged));
        movement.setFromProject(fromProject);
        movement.setFromProjectName(projectName(fromProject, asset.getLegacyAssignedProject()));
        movement.setToProject(toProject);
        movement.setToProjectName(projectName(toProject, null));
        movement.setFromLocation(fromLocation);
        movement.setFromLocationName(fromLocation != null ? fromLocation.getLocationName() : null);
        movement.setToLocation(toLocation);
        movement.setToLocationName(toLocation != null ? toLocation.getLocationName() : null);
        movement.setFromAssignedToId(fromAssignedToId);
        movement.setFromAssignedTo(fromAssignedTo);
        movement.setToAssignedToId(toAssignedToId);
        movement.setToAssignedTo(toAssignedTo);
        movement.setMovedAt(when);
        movement.setMovedBy(userContextService.getCurrentUserId());
        movement.setReason(reason);
        movement.setNotes(notes);
        movement.setReferenceNumber(referenceNumber);
        movement.setCorrectsMovementId(correctsMovementId);
        movement.setSiteTransferId(siteTransferId);

        AssetMovement appended = assetMovementRepository.save(movement);

        asset.setAssignedProject(toProject);
        asset.setLocation(toLocation);
        asset.setAssignedToId(toAssignedToId);
        asset.setAssignedTo(toAssignedTo);

        return appended;
    }

    /**
     * Refuses an entry dated before the one already at the end of the ledger.
     *
     * <p>A movement may be backdated, for one entered a few days after the machine actually
     * moved, but not past the last thing recorded. This is what keeps the asset's placement
     * columns honest: they are set from the entry being appended, so if an entry could land
     * before an existing later one, the asset would end up showing the older placement while
     * the ledger's last entry said something else, and the cache and the history would disagree.
     * That is precisely the failure this whole change exists to remove.
     *
     * <p>A movement that really did happen before the last recorded one is entered as a
     * correction of that entry, which states where the asset is and says what it supersedes.
     *
     * @throws InvalidRequestException if the entry is dated before the latest one on the ledger.
     */
    private void requireNotBeforeTheLatestEntry(Asset asset, LocalDateTime when) {
        assetMovementRepository
                .findFirstByAsset_IdAndOrganization_IdOrderByMovedAtDescIdDesc(
                        asset.getId(), TenantContext.getCurrentOrgId())
                .filter(latest -> when.isBefore(latest.getMovedAt()))
                .ifPresent(latest -> {
                    throw new InvalidRequestException("A movement of asset with ID " + asset.getId()
                            + " cannot be dated " + when + ", which is before the last entry on its"
                            + " ledger at " + latest.getMovedAt() + ". Entries are appended in the"
                            + " order things happened, and the asset's current placement is read off"
                            + " the last of them. Record a correction of entry " + latest.getId()
                            + " instead.");
                });
    }

    private LocalDateTime notBeforeTheLatestEntry(Asset asset, LocalDateTime when) {
        return assetMovementRepository
                .findFirstByAsset_IdAndOrganization_IdOrderByMovedAtDescIdDesc(
                        asset.getId(), TenantContext.getCurrentOrgId())
                .map(AssetMovement::getMovedAt)
                .filter(when::isBefore)
                .orElse(when);
    }

    /**
     * Refuses to move an asset by hand while it is on a site transfer in transit.
     *
     * <p>The transfer is what will put the asset at the receiving site when somebody there records
     * it arriving, or back where it was if the transfer is cancelled. A movement recorded on the
     * asset in the meantime would be overwritten by whichever of those happens, and the ledger
     * would carry a placement nobody can explain.
     *
     * @throws InvalidRequestException if the asset is on a transfer in transit.
     */
    private void requireNotInTransit(Asset asset) {
        siteTransferItemRepository
                .findFirstByAsset_IdAndAssetInTransitTrueAndOrganization_Id(
                        asset.getId(), TenantContext.getCurrentOrgId())
                .ifPresent(line -> {
                    throw new InvalidRequestException("Asset " + describe(asset) + " is in transit on site "
                            + "transfer " + line.getSiteTransfer().getTransferNumber() + " and cannot be "
                            + "moved any other way until that transfer is received or cancelled.");
                });
    }

    /**
     * Records an asset moving on a site transfer, and moves its placement with it.
     *
     * <p>Only the site transfer module calls this, for three events: a store-to-store move within
     * one project, which is complete the moment the transfer is written; the arrival of an asset
     * recorded on a receipt; and the correction a reversal of such a transfer writes. The
     * custodian is left as it was, since a transfer says where an asset went, not who took it on.
     *
     * @param asset             The asset, already taken under a write lock by the caller.
     * @param toProject         The project it moves to.
     * @param toLocation        The storage location it moves to, or null for none.
     * @param movedAt           When it moved, by the transfer's own date. Clamped so it does not
     *                          land before the asset's latest entry or in the future.
     * @param reason            Why it moved, naming the transfer.
     * @param referenceNumber   The transfer number.
     * @param siteTransferId    The transfer's id.
     * @param correctsMovementId The entry this one restates, set only by a reversal.
     * @return The entry appended.
     */
    public AssetMovement moveOnSiteTransfer(Asset asset, Project toProject, StorageLocation toLocation,
                                            LocalDateTime movedAt, String reason, String referenceNumber,
                                            Long siteTransferId, Long correctsMovementId) {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime when = movedAt == null || movedAt.isAfter(now) ? now : movedAt;
        AssetMovement movement = applyPlacement(asset, toProject, toLocation,
                asset.getAssignedToId(), asset.getAssignedTo(),
                reason, when, null, referenceNumber, correctsMovementId,
                Objects.requireNonNull(siteTransferId, "siteTransferId"), false);
        assetRepository.save(asset);
        return movement;
    }

    /** The asset's code and name, for a message a person reads. */
    public static String describe(Asset asset) {
        String code = asset.getAssetId() != null && !asset.getAssetId().isBlank()
                ? asset.getAssetId() : "#" + asset.getId();
        return code + (asset.getName() != null ? " (" + asset.getName() + ")" : "");
    }

    private AssetDto toDto(Asset asset) {
        AssetDto dto = assetMapper.toDto(asset);
        if (dto != null) {
            markInTransit(List.of(dto));
        }
        return dto;
    }

    /**
     * Fills in the transfer each asset is in transit on, in one read for the whole list rather
     * than one per asset.
     */
    private void markInTransit(List<AssetDto> dtos) {
        List<AssetDto> present = dtos.stream().filter(Objects::nonNull).toList();
        List<Long> ids = present.stream().map(AssetDto::getId).filter(Objects::nonNull).toList();
        if (ids.isEmpty()) {
            return;
        }
        Map<Long, SiteTransferItem> lines = siteTransferItemRepository
                .findByAsset_IdInAndAssetInTransitTrueAndOrganization_Id(ids, TenantContext.getCurrentOrgId())
                .stream()
                .collect(Collectors.toMap(line -> line.getAsset().getId(), Function.identity(), (a, b) -> a));
        for (AssetDto dto : present) {
            SiteTransferItem line = lines.get(dto.getId());
            if (line != null) {
                dto.setInTransitSiteTransferId(line.getSiteTransfer().getId());
                dto.setInTransitSiteTransferNumber(line.getSiteTransfer().getTransferNumber());
            }
        }
    }

    /** The kind of entry the change amounts to. A correction is always a correction. */
    private AssetMovementType movementType(boolean openingEntry, boolean correction,
                                           boolean projectChanged, boolean locationChanged) {
        if (correction) {
            return AssetMovementType.CORRECTION;
        }
        if (openingEntry) {
            return AssetMovementType.REGISTRATION;
        }
        return projectChanged || locationChanged
                ? AssetMovementType.TRANSFER
                : AssetMovementType.ASSIGNMENT;
    }

    private Long idOf(Project project) {
        return project != null ? project.getId() : null;
    }

    private Long idOf(StorageLocation location) {
        return location != null ? location.getId() : null;
    }

    /** The project's name for the snapshot, falling back to text the asset carried before the reference. */
    private String projectName(Project project, String fallback) {
        return project != null ? project.getProjectName() : fallback;
    }

    private String reasonOrDefault(String supplied, String fallback) {
        return supplied != null && !supplied.isBlank() ? supplied : fallback;
    }

    private Asset requireAsset(Long id) {
        return assetRepository.findByIdAndOrganization_Id(id, TenantContext.getCurrentOrgId())
                .orElseThrow(() -> notFound(id));
    }

    /**
     * The asset, if the caller may act on it this way. One they may not read is reported missing, as one
     * in another organization is, so an asset's existence is not given away; one they may read but not
     * act on this way is refused.
     */
    private Asset requireAsset(Long id, String action) {
        Asset asset = requireAsset(id);
        RecordFacts facts = AssetAccess.facts(asset);
        if (!assetAccess.allows(AccessPermission.READ, facts)) {
            throw notFound(id);
        }
        if (!AccessPermission.READ.equals(action)) {
            assetAccess.require(action, facts);
        }
        return asset;
    }

    private static ResourceNotFoundException notFound(Long id) {
        return new ResourceNotFoundException("Asset with ID " + id + " was not found in this organization");
    }

    /**
     * The project a create or update payload puts the asset on.
     *
     * <p>{@code assignedProjectId} is the field to send. The legacy {@code assignedProject} name
     * is honoured only when no id is given, and only because the deployed web client still sends
     * it: without this, the first save of an asset from an un-updated client would take the asset
     * off its project and record a movement to nowhere for it. The name is resolved by the rule
     * the reference migration used, so it resolves at runtime exactly as it did in the backfill.
     *
     * <p>A name the payload did not change leaves the asset where it is, whether or not it ever
     * resolved. A changed name that resolves to nothing, or to more than one project, is refused:
     * the caller is told to send an id rather than having the asset's project quietly cleared.
     *
     * @throws InvalidRequestException if a changed name resolves to no project or to several.
     */
    private Project resolveAssignedProject(Asset asset, AssetCreationDto dto) {
        if (dto.getAssignedProjectId() != null) {
            return resolveProject(dto.getAssignedProjectId());
        }
        String name = dto.getAssignedProject();
        if (name == null || name.isBlank()) {
            return null;
        }
        if (namesTheAssetsCurrentProject(asset, name)) {
            return asset.getAssignedProject();
        }
        List<Project> matches = projectRepository.findByNormalisedName(
                TenantContext.getCurrentOrgId(), name.trim().toLowerCase(Locale.ROOT));
        if (matches.size() != 1) {
            throw new InvalidRequestException("The project name \"" + name + "\" "
                    + (matches.isEmpty() ? "names no project in this organization"
                            : "names " + matches.size() + " projects in this organization")
                    + ". Send assignedProjectId instead, so the asset is put on a project that"
                    + " actually exists rather than on a guess.");
        }
        return matches.get(0);
    }

    /** Whether the name the payload sent is the one the asset already reads as, unchanged. */
    private boolean namesTheAssetsCurrentProject(Asset asset, String name) {
        String trimmed = name.trim();
        if (asset.getAssignedProject() != null) {
            return trimmed.equalsIgnoreCase(safeTrim(asset.getAssignedProject().getProjectName()));
        }
        return trimmed.equalsIgnoreCase(safeTrim(asset.getLegacyAssignedProject()));
    }

    private String safeTrim(String value) {
        return value != null ? value.trim() : null;
    }

    private Project resolveProject(Long projectId) {
        if (projectId == null) {
            return null;
        }
        return projectRepository.findByIdAndOrganization_Id(projectId, TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException("Project with ID " + projectId + " was not found in this organization"));
    }

    private StorageLocation resolveLocation(Long locationId) {
        if (locationId == null) {
            return null;
        }
        return storageLocationRepository.findByIdAndOrganization_Id(locationId, TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException("Storage location with ID " + locationId + " was not found in this organization"));
    }

    /**
     * Copies the mutable fields from the creation DTO onto the asset, resolving the vendor.
     *
     * <p>Where the asset is and who holds it is deliberately not here: those four columns are
     * set only by {@link #applyPlacement}, alongside the ledger entry that explains them.
     */
    private void applyFields(Asset asset, AssetCreationDto dto) {
        asset.setAssetId(dto.getAssetId());
        asset.setName(dto.getName());
        asset.setDescription(dto.getDescription());
        asset.setType(dto.getType());
        asset.setCategory(dto.getCategory());
        asset.setStatus(dto.getStatus());
        asset.setAssetCondition(dto.getAssetCondition());
        asset.setPurchaseDate(dto.getPurchaseDate());
        asset.setPurchasePrice(dto.getPurchasePrice());
        asset.setCurrentValue(dto.getCurrentValue());
        asset.setDepreciationRate(dto.getDepreciationRate());
        asset.setManufacturer(dto.getManufacturer());
        asset.setModel(dto.getModel());
        asset.setSerialNumber(dto.getSerialNumber());
        asset.setRegistrationNumber(dto.getRegistrationNumber());
        asset.setWarrantyExpiry(dto.getWarrantyExpiry());
        asset.setLastMaintenanceDate(dto.getLastMaintenanceDate());
        asset.setNextMaintenanceDate(dto.getNextMaintenanceDate());
        asset.setInsuranceExpiry(dto.getInsuranceExpiry());
        asset.setMaintenanceSchedule(dto.getMaintenanceSchedule());
        asset.setUsageHours(dto.getUsageHours());
        asset.setMaxUsageHours(dto.getMaxUsageHours());
        asset.setFuelType(dto.getFuelType());
        asset.setInsuranceProvider(dto.getInsuranceProvider());
        asset.setPolicyNumber(dto.getPolicyNumber());
        asset.setNotes(dto.getNotes());

        Vendor vendor = null;
        if (dto.getVendorId() != null) {
            vendor = vendorRepository.findByIdAndOrganization_Id(dto.getVendorId(), TenantContext.getCurrentOrgId())
                    .orElseThrow(() -> new ResourceNotFoundException("Vendor with ID " + dto.getVendorId() + " was not found in this organization"));
        }
        asset.setVendor(vendor);
    }
}
