package org.tornotron.echno_backend.billing.services;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.billing.*;
import org.tornotron.echno_backend.billing.components.SubscriptionCache;
import org.tornotron.echno_backend.billing.entitlement.ManualTrial;
import org.tornotron.echno_backend.billing.entitlement.PastDueGracePolicy;
import org.tornotron.echno_backend.billing.dto.BillingMapper;
import org.tornotron.echno_backend.billing.dto.FeatureAccessResultDto;
import org.tornotron.echno_backend.billing.dto.SubscriptionDto;
import org.tornotron.echno_backend.billing.enums.BillingPeriod;
import org.tornotron.echno_backend.billing.enums.FeatureType;
import org.tornotron.echno_backend.billing.enums.QuotaPeriod;
import org.tornotron.echno_backend.billing.enums.SubscriptionStatus;
import org.tornotron.echno_backend.billing.gateway.ProviderId;
import org.tornotron.echno_backend.billing.repositories.PlanRepository;
import org.tornotron.echno_backend.billing.repositories.SubscriptionRepository;
import org.tornotron.echno_backend.billing.repositories.UsageRecordRepository;
import org.tornotron.echno_backend.billing.snapshot.PlanFeatureSnapshot;
import org.tornotron.echno_backend.billing.snapshot.PlanSnapshot;
import org.tornotron.echno_backend.billing.snapshot.SubscriptionSnapshot;
import org.tornotron.echno_backend.common.exception.DuplicateResourceException;
import org.tornotron.echno_backend.common.exception.NoActiveSubscriptionException;
import org.tornotron.echno_backend.common.exception.PlanNotFoundException;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.function.ToLongFunction;

/**
 * Subscription lifecycle and feature-access checks for the SaaS billing model.
 *
 * <p>Resolves an organization's active subscription (cached per organization), decides
 * whether the organization may use a feature given its plan and any per-feature quota, and
 * records metered usage. Quota windows are computed per {@link QuotaPeriod} (hourly through
 * annual, plus an all-time bucket). Creating, changing, and canceling a subscription each
 * evict the organization's cache entry so the next access re-reads the current state.
 *
 * <p>Everything here is keyed on the organization. A plan is a tier an organization buys, so
 * the entitlement question is always "does this organization hold it", whoever is asking. The
 * user id that some methods take is recorded on the row as who bought or consumed something and
 * never decides anything.
 *
 * <p>Entities never leave this class, and never reach the cache either. Every method that a
 * caller can reach returns a DTO built while the persistence context is still open, because
 * {@code spring.jpa.open-in-view} is off and {@link Subscription#getPlan()} and
 * {@link Plan#getPlanFeatures()} are both lazy: mapping a subscription anywhere outside a
 * transaction throws {@code LazyInitializationException}. Reads that go through the cache work
 * on a {@link SubscriptionSnapshot}, an immutable copy taken inside the loading transaction,
 * which is the only form of the row that is safe to hold once that transaction is gone.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class SubscriptionService {

    private final SubscriptionRepository subscriptionRepository;
    private final PlanRepository planRepository;
    private final UsageRecordRepository usageRecordRepository;
    private final SubscriptionCache subscriptionCache;
    private final PastDueGracePolicy gracePolicy;

    /**
     * Returns the organization's active subscription as a DTO.
     *
     * @param organizationId The ID of the organization whose subscription to resolve.
     * @return The active subscription, or empty if the organization has none.
     */
    @Transactional(readOnly = true)
    public Optional<SubscriptionDto> getActiveSubscription(Long organizationId) {
        return loadActiveSubscription(organizationId).map(BillingMapper::toSubscriptionDto);
    }

    /**
     * Returns every subscription the organization has ever held, most recently created first.
     *
     * @param organizationId The ID of the organization whose subscriptions to list.
     * @return The organization's subscription history, newest first, empty if it has none.
     */
    @Transactional(readOnly = true)
    public List<SubscriptionDto> getSubscriptionHistory(Long organizationId) {
        return BillingMapper.toSubscriptionDtoList(
                subscriptionRepository.findByOrganizationIdOrderByCreatedAtDescIdDesc(organizationId));
    }

    /**
     * Loads a snapshot of the organization's active subscription, serving it from the cache when
     * present.
     *
     * <p>On a cache miss it queries the repository and, if a subscription is found, copies it and
     * its plan into a snapshot before the transaction that loaded it ends, then caches that. The
     * entity itself is never handed out and never cached, so nothing downstream can be holding a
     * detached instance whose uninitialized parts throw {@code LazyInitializationException} in a
     * later transaction that cannot reattach it.
     *
     * <p>Taking the copy is what the fetch joins on {@code findActiveSubscription} are
     * for now. Without them the copy still comes out complete, because it is built inside the
     * transaction and the lazy reads resolve there, but it costs a query per plan feature on
     * every miss instead of one query for the graph. Weakening them is a performance regression
     * rather than a correctness one, which is a change of kind: it used to be the thing standing
     * between the cache and a 500.
     *
     * <p>A cached snapshot is re-checked against its period end on every hit. The repository
     * query excludes a lapsed row, but a row cached while live can lapse inside the cache's
     * expiry window, and the snapshot keeps the timestamp so the check costs nothing. A change
     * made on another replica reaches this one within that expiry at the latest; see
     * {@link SubscriptionCache}.
     *
     * @param organizationId The ID of the organization whose subscription to resolve.
     * @return A snapshot of the active subscription, or empty if the organization has none.
     */
    private Optional<SubscriptionSnapshot> loadActiveSubscription(Long organizationId) {

        Instant now = Instant.now();
        SubscriptionSnapshot cached = subscriptionCache.get(organizationId);
        if(cached != null) {
            if (!gracePolicy.hasLapsed(cached, now)) {
                return Optional.of(cached);
            }
            subscriptionCache.evict(organizationId);
        }

        // Taken before the query: an eviction between here and the put means what was loaded
        // may predate the write behind it, and the put then declines to keep it.
        long epoch = subscriptionCache.epoch();
        Optional<SubscriptionSnapshot> subscription = subscriptionRepository
                .findActiveSubscription(organizationId)
                .map(BillingMapper::toSubscriptionSnapshot)
                .or(() -> pastDueWithinGrace(organizationId, now));

        subscription.ifPresent(snapshot -> subscriptionCache.put(organizationId, snapshot, epoch));

        return subscription;
    }

    /**
     * The organization's past-due subscription while its grace window is still open. A
     * PAST_DUE row is a failed renewal the provider is still retrying, so its period has
     * usually ended; the grace policy, not the period, decides whether it still entitles.
     */
    private Optional<SubscriptionSnapshot> pastDueWithinGrace(Long organizationId, Instant now) {
        return subscriptionRepository.findPastDueSubscriptions(organizationId).stream()
                .map(BillingMapper::toSubscriptionSnapshot)
                .filter(snapshot -> !gracePolicy.hasLapsed(snapshot, now))
                .findFirst();
    }

    /**
     * The denial for an organization with no entitling subscription: names the ended grace
     * window when a past-due row is what it has, so the reason says why access stopped today
     * rather than reading as never subscribed.
     */
    private FeatureAccessResultDto noEntitlement(Long organizationId) {
        return subscriptionRepository.findPastDueSubscriptions(organizationId).stream()
                .map(BillingMapper::toSubscriptionSnapshot)
                .map(gracePolicy::entitledUntil)
                .max(Instant::compareTo)
                .map(until -> FeatureAccessResultDto.pastDueGraceEnded(until, gracePolicy.graceDays()))
                .orElseGet(FeatureAccessResultDto::noSubscription);
    }

    /**
     * Loads the organization's active subscription entity for a caller that is about to change
     * it, always from the database and never from the cache.
     *
     * <p>{@link #loadActiveSubscription(Long)} answers from the cache, with a snapshot that is
     * immutable and detached from any persistence context. Nothing a write path did to it would
     * reach the database, and the shape of the change a write needs to make is a change to a
     * managed entity. Reading fresh gives the caller one of its own, so the change is confined
     * to its transaction and reaches other callers only through the eviction on
     * {@link SubscriptionCache#evictOnWrite(Long)}. That the snapshot cannot be mutated in the
     * first place is what closed the older hazard here, where the write path resolved its
     * subscription through the cache and set fields straight onto the instance every concurrent
     * reader of that organization was sharing.
     *
     * <p>The read deliberately does not populate the cache either. The row is about to change,
     * so caching what it looks like now would only have to be undone.
     *
     * @param organizationId The ID of the organization whose subscription is about to be changed.
     * @return The active subscription as a managed entity, or empty if the organization has none.
     */
    private Optional<Subscription> loadActiveSubscriptionForWrite(Long organizationId) {
        return subscriptionRepository.findActiveSubscription(organizationId);
    }

    /**
     * Decides whether an organization may use a feature under its active plan.
     *
     * <p>Resolves the organization's subscription and the matching plan feature, then evaluates
     * access:
     * a boolean feature is allowed when enabled, a quota feature is checked against usage in the
     * current period, and a feature with neither constraint is allowed outright. Absence of a
     * subscription or of the feature in the plan yields the corresponding denial result.
     *
     * @param organizationId The ID of the organization requesting access.
     * @param featureCode The code of the feature to check.
     * @return The access result, describing whether access is allowed and, for quota features, the current usage against the limit.
     */
    @Transactional(readOnly = true)
    public FeatureAccessResultDto checkFeatureAccess(Long organizationId, String featureCode) {
        return checkFeatureAccess(organizationId, featureCode,
                planFeature -> recordedUsage(organizationId, planFeature));
    }

    /**
     * {@link #checkFeatureAccess(Long, String)} for a quota whose usage the caller measures
     * itself instead of reading it from the usage records.
     *
     * <p>Some limits are a count of things that exist, not a sum of events in a period. The
     * organization limit is the case in point: how many organizations an account has is a row
     * count on the organization table, which a creation and a deletion keep correct on their
     * own. Metering it as events made it depend on every creation and every deletion having
     * written a usage row against the right organization, and the first creation never could
     * (#1161). Everything else, the subscription, a trial that has ended, past-due grace and the
     * limit itself, is decided exactly as for a recorded quota.
     *
     * @param organizationId The organization whose plan supplies the limit.
     * @param featureCode    The code of the feature to check.
     * @param currentUsage   What has been used against the limit, as measured by the caller.
     * @return The access result, carrying the caller's figure as the current usage.
     */
    @Transactional(readOnly = true)
    public FeatureAccessResultDto checkFeatureAccess(Long organizationId, String featureCode, long currentUsage) {
        return checkFeatureAccess(organizationId, featureCode, planFeature -> currentUsage);
    }

    private FeatureAccessResultDto checkFeatureAccess(Long organizationId, String featureCode,
                                                      ToLongFunction<PlanFeatureSnapshot> usage) {
        Optional<SubscriptionSnapshot> subscriptionOptional = loadActiveSubscription(organizationId);

        if(subscriptionOptional.isEmpty()) {
            return afterEndedManualTrial(organizationId, featureCode, usage)
                    .orElseGet(() -> noEntitlement(organizationId));
        }

        SubscriptionSnapshot subscription = subscriptionOptional.get();
        FeatureAccessResultDto access = checkPlanAccess(subscription.plan(), featureCode, usage);
        if (access.allowed() && subscription.status() == SubscriptionStatus.PAST_DUE) {
            // Only an allowed result says so; a denial keeps its own reason (disabled, quota).
            return access.withinPastDueGrace(gracePolicy.entitledUntil(subscription), gracePolicy.graceDays());
        }
        return access;
    }

    /**
     * The answer for an organization whose manual trial has ended but which the expiry sweep
     * has not yet moved to the Free plan: the Free plan's own answer, so the drop takes effect
     * at the trial end rather than at the sweep's next pass. A feature the Free plan does not
     * include is refused with a reason that names the ended trial; any other answer (allowed,
     * disabled, over quota) is the Free plan's own. Empty when the organization has no such
     * trial, or when no Free plan exists to fall back to.
     */
    private Optional<FeatureAccessResultDto> afterEndedManualTrial(Long organizationId, String featureCode,
                                                                   ToLongFunction<PlanFeatureSnapshot> usage) {
        Optional<Subscription> endedTrial = subscriptionRepository
                .findEndedManualTrials(organizationId, Instant.now()).stream().findFirst();
        if (endedTrial.isEmpty()) {
            return Optional.empty();
        }
        Instant trialEnd = endedTrial.get().getTrialEnd();
        return planRepository.findByCodeWithFeatures(ManualTrial.FALLBACK_PLAN_CODE)
                .map(BillingMapper::toPlanSnapshot)
                .map(free -> free.feature(featureCode).isEmpty()
                        ? FeatureAccessResultDto.trialEnded(trialEnd)
                        : checkPlanAccess(free, featureCode, usage));
    }

    private FeatureAccessResultDto checkPlanAccess(PlanSnapshot plan, String featureCode,
                                                   ToLongFunction<PlanFeatureSnapshot> usage) {
        Optional<PlanFeatureSnapshot> planFeatureOptional = plan == null ? Optional.empty() : plan.feature(featureCode);

        if(planFeatureOptional.isEmpty()) {
            return FeatureAccessResultDto.featureNotInPlan();
        }

        PlanFeatureSnapshot planFeature = planFeatureOptional.get();

        if(planFeature.featureType() == FeatureType.BOOLEAN) {
            return planFeature.isFeatureEnabled()
                    ? FeatureAccessResultDto.unmetered()
                    : FeatureAccessResultDto.featureDisabled();
        }

        if(planFeature.hasQuota()) {
            return checkQuotaAccess(planFeature, usage.applyAsLong(planFeature));
        }

        return FeatureAccessResultDto.unmetered();
    }

    /**
     * Counts what the organization has already used of a metered feature in the current period.
     *
     * <p>The count is always a query. Usage moves on every metered request and is the one input
     * to an entitlement decision that could not be cached behind the subscription without being
     * wrong almost immediately, so it is deliberately left out of the snapshot. The snapshot
     * supplies the period and the feature id the usage rows are keyed on.
     */
    private long recordedUsage(Long organizationId, PlanFeatureSnapshot planFeature) {
        Instant[] periodBounds = calculatePeriodBounds(planFeature.quotaPeriod());
        return usageRecordRepository.sumUsageForPeriod(
                organizationId,
                planFeature.featureId(),
                periodBounds[0],
                periodBounds[1]
        );
    }

    /** Compares what has been used of a metered feature against the plan's limit. */
    private static FeatureAccessResultDto checkQuotaAccess(PlanFeatureSnapshot planFeature, long currentUsage) {
        Long quotaLimit = planFeature.quotaLimit();
        if(currentUsage >= quotaLimit) {
            return FeatureAccessResultDto.quotaExceeded(currentUsage, quotaLimit);
        }

        return FeatureAccessResultDto.allowed(currentUsage, quotaLimit);
    }

    /**
     * The start and end of the quota window a usage record falls in, for a given period.
     *
     * <p>Computed in UTC, deliberately. These bounds are both the window
     * {@link #recordedUsage} sums existing usage over and the {@code periodStart} and
     * {@code periodEnd} {@link #recordUsage} stamps on every {@link UsageRecord} it writes, so
     * the two only line up while every process computing them agrees on where a period begins.
     * They were derived from {@code ZoneId.systemDefault()}, which made that agreement a
     * property of the container's timezone: a month or year boundary moves by a whole day
     * between two zones, which moves a user between quota periods and can allow or refuse them
     * against a window that does not match the rows being counted.
     *
     * @param period The quota period to compute the current window for.
     * @return The window start and end, in that order.
     */
    private Instant[] calculatePeriodBounds(QuotaPeriod period) {
        Instant now = Instant.now();
        ZonedDateTime zdt = now.atZone(ZoneOffset.UTC);

        switch (period) {
            case HOURLY:
                ZonedDateTime startOfHour = zdt.truncatedTo(ChronoUnit.HOURS);
                return new Instant[]{
                        startOfHour.toInstant(),
                        startOfHour.plusHours(1).toInstant()
                };
            case DAILY:
                ZonedDateTime startOfDay = zdt.truncatedTo(ChronoUnit.DAYS);
                return new Instant[]{
                        startOfDay.toInstant(),
                        startOfDay.plusDays(1).toInstant()
                };

            case MONTHLY:
                ZonedDateTime startOfMonth = zdt.withDayOfMonth(1).truncatedTo(ChronoUnit.DAYS);
                return new Instant[]{
                        startOfMonth.toInstant(),
                        startOfMonth.plusMonths(1).toInstant()
                };

            case ANNUAL:
                ZonedDateTime startOfYear = zdt.withDayOfYear(1).truncatedTo(ChronoUnit.DAYS);
                return new Instant[]{
                        startOfYear.toInstant(),
                        startOfYear.plusYears(1).toInstant()
                };

            case TOTAL:
                return new Instant[]{
                        Instant.EPOCH,
                        now.plus(36500, ChronoUnit.DAYS) // 100 years approx, safe for DB
                };

            default:
                throw new IllegalArgumentException("Unsupported quota period '" + period + "'");
        }

    }

    /**
     * Records a usage amount against a metered feature for the current quota period.
     *
     * <p>If the organization has no active subscription or the feature is not in its plan, the
     * call is logged and ignored rather than raising. On success it writes a usage record for the
     * feature's current period.
     *
     * <p>It does not evict the organization's cached subscription, and used to. Nothing about the
     * subscription or its plan changes here, and the usage this writes is not part of what the
     * cache holds: {@link #recordedUsage} sums it from the usage table on every check. The
     * eviction bought no freshness and cost the entry, on the one path that runs on every
     * metered request, which is where the cache is meant to earn its keep.
     *
     * @param organizationId The ID of the organization consuming the feature.
     * @param userId The ID of the user who triggered the consumption, recorded for the audit trail.
     * @param featureCode The code of the feature being consumed.
     * @param amount The quantity to record for this usage event.
     */
    @Transactional
    public void recordUsage(Long organizationId, Long userId, String featureCode, Long amount) {
        Optional<SubscriptionSnapshot> subscriptionOptional = loadActiveSubscription(organizationId);
        if(subscriptionOptional.isEmpty()) {
            log.warn("Attempted to record usage for organization without active subscription: {}", organizationId);
            return;
        }

        SubscriptionSnapshot subscription = subscriptionOptional.get();

        PlanFeatureSnapshot planFeature = subscription.feature(featureCode).orElse(null);

        if(planFeature == null) {
            log.warn("Feature {} not found in organization's plan", featureCode);
            return;
        }

        QuotaPeriod period = planFeature.quotaPeriod() != null
                ? planFeature.quotaPeriod()
                : QuotaPeriod.MONTHLY;

        Instant[] periodBounds = calculatePeriodBounds(period);

        UsageRecord usageRecord = UsageRecord.builder()
                .organizationId(organizationId)
                .userId(userId)
                .subscriptionId(subscription.id())
                .featureId(planFeature.featureId())
                .usageAmount(amount)
                .periodStart(periodBounds[0])
                .periodEnd(periodBounds[1])
                .build();

        usageRecordRepository.save(usageRecord);
    }

    /**
     * {@link #recordUsage}, in a transaction of its own, for a caller whose transaction has just
     * committed (a {@code TransactionSynchronization#afterCommit} callback). The committed
     * transaction's resources are still bound to the thread there, so {@link #recordUsage} would
     * join a transaction that never commits again and the usage row would be lost.
     *
     * @param organizationId The ID of the organization consuming the feature.
     * @param userId The ID of the user who triggered the consumption.
     * @param featureCode The code of the feature being consumed.
     * @param amount The quantity to record for this usage event.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordUsageAfterCommit(Long organizationId, Long userId, String featureCode, Long amount) {
        recordUsage(organizationId, userId, featureCode, amount);
    }

    /**
     * Subscribes an organization to a plan, starting a trial when the plan offers trial days.
     *
     * <p>The current period runs 365 days for an annual billing period and 30 days otherwise.
     * A plan with trial days starts the subscription in the trialing state with the trial window
     * set; otherwise it starts active. The organization's cached subscription is evicted.
     *
     * @param organizationId The ID of the organization to subscribe.
     * @param purchasedByUserId The ID of the user buying it, recorded on the row; may be null.
     * @param planCode The code of the plan to subscribe to.
     * @param billingPeriod The billing period that sets the current period length.
     * @return The created subscription, as a DTO.
     * @throws DuplicateResourceException if the organization already has an active subscription.
     * @throws PlanNotFoundException if no plan with the given code exists.
     */
    @Transactional
    public SubscriptionDto createSubscription(Long organizationId, Long purchasedByUserId,
                                              String planCode, BillingPeriod billingPeriod) {
        if (loadActiveSubscriptionForWrite(organizationId).isPresent()) {
            throw new DuplicateResourceException(
                    "Organization " + organizationId + " already has an active subscription; use change-plan to switch plans instead");
        }

        Plan plan = planRepository.findByCodeWithFeatures(planCode)
                .orElseThrow(() -> new PlanNotFoundException("Plan with code '" + planCode + "' was not found"));

        Instant now = Instant.now();
        Instant periodEnd;
        if (billingPeriod == BillingPeriod.ANNUAL) {
            periodEnd = now.plus(365, ChronoUnit.DAYS);
        } else {
            periodEnd = now.plus(30, ChronoUnit.DAYS);
        }

        Subscription subscription = Subscription.builder()
                .organizationId(organizationId)
                .userId(purchasedByUserId)
                .plan(plan)
                .status(plan.getTrialDays() > 0 ? SubscriptionStatus.TRIALING : SubscriptionStatus.ACTIVE)
                .currentPeriodStart(now)
                .currentPeriodEnd(periodEnd)
                .trialStart(plan.getTrialDays() > 0 ? now : null)
                .trialEnd(plan.getTrialDays() > 0 ? now.plus(plan.getTrialDays(), ChronoUnit.DAYS) : null)
                .build();

        subscription = subscriptionRepository.save(subscription);

        subscriptionCache.evictOnWrite(organizationId);

        log.info("Created subscription {} for organization {} on plan {} ({})",
                subscription.getId(), organizationId, planCode, billingPeriod);

        return BillingMapper.toSubscriptionDto(subscription);
    }

    /**
     * Switches an organization's active subscription to a different plan.
     *
     * <p>The subscription keeps its period and status; only the plan changes. The organization's
     * cached subscription is evicted.
     *
     * @param organizationId The ID of the organization whose plan to change.
     * @param newPlanCode The code of the new plan; it must be active.
     * @return The updated subscription, as a DTO.
     * @throws NoActiveSubscriptionException if the organization has no active subscription.
     * @throws PlanNotFoundException if no active plan with the given code exists.
     */
    @Transactional
    public SubscriptionDto changeSubscription(Long organizationId, String newPlanCode) {
        Subscription currentSubscription = loadActiveSubscriptionForWrite(organizationId)
                .orElseThrow(() -> new NoActiveSubscriptionException("Organization " + organizationId + " has no active subscription"));
        requireManual(currentSubscription, "change-plan");

        Plan newPlan = planRepository.findByCodeAndIsActiveTrue(newPlanCode)
                .orElseThrow(() -> new PlanNotFoundException("Active plan with code '" + newPlanCode + "' was not found"));

        currentSubscription.setPlan(newPlan);
        currentSubscription = subscriptionRepository.save(currentSubscription);

        subscriptionCache.evictOnWrite(organizationId);

        log.info("Changed subscription {} for organization {} to plan {}",
                currentSubscription.getId(), organizationId, newPlanCode);

        return BillingMapper.toSubscriptionDto(currentSubscription);

    }

    /**
     * Cancels an organization's active subscription, now or at the end of the current period.
     *
     * <p>An immediate cancellation sets the status to canceled and stamps the cancellation time;
     * a deferred one flags the subscription to end at period end but leaves it active until then.
     * The organization's cached subscription is evicted.
     *
     * @param organizationId The ID of the organization whose subscription to cancel.
     * @param immediate {@code true} to cancel at once, {@code false} to cancel at period end.
     * @throws NoActiveSubscriptionException if the organization has no active subscription.
     */
    @Transactional
    public void cancelSubscription(Long organizationId, boolean immediate) {

       Subscription subscription = loadActiveSubscriptionForWrite(organizationId)
               .orElseThrow(() -> new NoActiveSubscriptionException("Organization " + organizationId + " has no active subscription"));
       requireManual(subscription, "cancel");

       if(immediate) {
           subscription.setStatus(SubscriptionStatus.CANCELED);
           subscription.setCanceledAt(Instant.now());
       } else {
           subscription.setCancelAtPeriodEnd(true);
       }

       subscriptionRepository.save(subscription);
       subscriptionCache.evictOnWrite(organizationId);

       log.info("Canceled subscription {} for organization {} (immediate: {})",
               subscription.getId(), organizationId, immediate);
    }

    /**
     * The direct lifecycle writes here are for manual rows only. A provider-backed row is moved
     * by the provider's answer through {@link SubscriptionLifecycleService}; writing it here
     * would show the organization a state the provider does not hold (a cancel the mandate
     * never saw, a plan the provider keeps billing the old price for).
     */
    private static void requireManual(Subscription row, String action) {
        if (row.getProvider() != null && row.getProvider() != ProviderId.MANUAL && row.getExternalSubscriptionId() != null) {
            throw new IllegalStateException("Subscription " + row.getId() + " is backed by " + row.getProvider()
                    + "; " + action + " must go through the gateway path");
        }
    }

    /** The projection row for a provider subscription, as a DTO. */
    @Transactional(readOnly = true)
    public Optional<SubscriptionDto> getProviderSubscription(ProviderId provider, String externalSubscriptionId) {
        return subscriptionRepository.findByProviderAndExternalSubscriptionId(provider, externalSubscriptionId)
                .map(BillingMapper::toSubscriptionDto);
    }

    /**
     * Records that the organization's cancel reached the provider. The status itself is the
     * projection's to write from the provider's answer; this stamps the request so a later
     * charge event never re-activates the row, and sets the period-end flag when the provider
     * took the cancel as scheduled rather than immediate.
     */
    @Transactional
    public void markCancelRequested(ProviderId provider, String externalSubscriptionId, boolean atPeriodEnd) {
        Subscription row = subscriptionRepository.findByProviderAndExternalSubscriptionId(provider, externalSubscriptionId)
                .orElseThrow(() -> new NoActiveSubscriptionException("No projected subscription for " + provider + " " + externalSubscriptionId));
        row.setCancelRequestedAt(Instant.now());
        row.setCancelAtPeriodEnd(atPeriodEnd);
        if (row.getCancellationReason() == null) {
            row.setCancellationReason("Cancelled by the organization");
        }
        subscriptionRepository.save(row);
        subscriptionCache.evictOnWrite(row.getOrganizationId());
    }



}
