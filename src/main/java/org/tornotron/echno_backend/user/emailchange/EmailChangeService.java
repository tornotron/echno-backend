package org.tornotron.echno_backend.user.emailchange;

import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.lang.Nullable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.tornotron.echno_backend.common.exception.DuplicateResourceException;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.identity.EmailUnavailableException;
import org.tornotron.echno_backend.common.identity.ExternalUserId;
import org.tornotron.echno_backend.common.identity.IdentityProvider;
import org.tornotron.echno_backend.common.identity.link.UserIdentityLookup;
import org.tornotron.echno_backend.common.identity.task.EmailChangeDelivery;
import org.tornotron.echno_backend.common.identity.task.IdentityTaskQueue;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.pagination.PageQuery;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.leave.NotificationDraft;
import org.tornotron.echno_backend.leave.NotificationService;
import org.tornotron.echno_backend.leave.enums.NotificationType;
import org.tornotron.echno_backend.modules.access.api.AccessChanges;
import org.tornotron.echno_backend.modules.access.api.AccessRoleHolders;
import org.tornotron.echno_backend.user.User;
import org.tornotron.echno_backend.user.UserContextService;
import org.tornotron.echno_backend.user.UserRepository;
import org.tornotron.echno_backend.user.emailchange.dto.EmailChangeRequestDto;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Changing the address a person signs in with. The person asks, and a System Admin of the
 * organization approves or rejects (Anand's rule on ClickUp 14zdkkvx4gf: the person does not change it
 * on their own). On approval the identity provider is changed first, through the identity task queue,
 * and Echno's record follows once the provider has the new address, so the profile never shows an
 * address the person cannot sign in with.
 */
@Service
@Slf4j
public class EmailChangeService implements EmailChangeDelivery {

    static final String TARGET = "email-change-request";
    static final String REQUESTED = "email-change.requested";
    static final String CANCELLED = "email-change.cancelled";
    static final String APPROVED = "email-change.approved";
    static final String REJECTED = "email-change.rejected";
    static final String APPLIED = "email-change.applied";
    static final String FAILED = "email-change.failed";

    /** Where the System Admins decide, and where the person sees their request. */
    static final String ADMIN_PAGE = "/users/dashboard/workforce/employees/email-changes";
    static final String PROFILE_PAGE = "/profile";

    private static final int REASON_LENGTH = 500;
    /** Width of {@code notification.message}. */
    private static final int NOTIFICATION_LENGTH = 1000;
    /** One answer for every unavailable address, so a refusal reveals nothing about other people's requests. */
    private static final String UNAVAILABLE = "This address is not available";

    private static final String COLUMNS = """
            r.id, r.user_id, u.name AS user_name, r.current_email, r.new_email, r.status, r.requested_at,
            r.decided_by_user_id, d.name AS decided_by_name, r.decided_at, r.rejection_reason, r.applied_at,
            r.failure_reason, r.organization_id
            """;
    private static final String FROM = """
            FROM email_change_request r
            JOIN users_table u ON u.id = r.user_id
            LEFT JOIN users_table d ON d.id = r.decided_by_user_id
            """;

    private final JdbcTemplate jdbc;
    private final UserContextService users;
    private final UserRepository userRepository;
    private final UserIdentityLookup identities;
    private final IdentityProvider provider;
    private final IdentityTaskQueue tasks;
    private final AccessChanges changes;
    private final AccessRoleHolders roleHolders;
    private final EmployeeRepository employees;
    private final NotificationService notifications;
    private final TransactionTemplate transaction;

    public EmailChangeService(JdbcTemplate jdbc, UserContextService users, UserRepository userRepository,
                              UserIdentityLookup identities, IdentityProvider provider, IdentityTaskQueue tasks,
                              AccessChanges changes, AccessRoleHolders roleHolders, EmployeeRepository employees,
                              NotificationService notifications, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.users = users;
        this.userRepository = userRepository;
        this.identities = identities;
        this.provider = provider;
        this.tasks = tasks;
        this.changes = changes;
        this.roleHolders = roleHolders;
        this.employees = employees;
        this.notifications = notifications;
        this.transaction = new TransactionTemplate(transactions);
    }

    // --- The person ------------------------------------------------------------------------------

    /**
     * Records the caller's request and tells the organization's System Admins. Refused when the address
     * is the caller's own already, belongs to another account, or the caller has a request still open.
     */
    @Transactional
    public EmailChangeRequestDto request(String newEmail) {
        Long organization = currentOrganization();
        User caller = currentUser();
        String address = normalized(newEmail);
        if (caller.getEmail() != null && normalized(caller.getEmail()).equals(address)) {
            throw new InvalidRequestException("This is already the address you sign in with");
        }
        refuseIfTaken(address, caller.getId());
        Integer open = jdbc.queryForObject(
                "SELECT count(*) FROM email_change_request WHERE user_id = ? AND status IN ('PENDING', 'APPROVED')",
                Integer.class, caller.getId());
        if (open != null && open > 0) {
            throw new DuplicateResourceException("You already have an email change waiting. Cancel it to ask for "
                    + "a different address.");
        }
        UUID id = UUID.randomUUID();
        try {
            jdbc.update("""
                    INSERT INTO email_change_request (id, organization_id, user_id, current_email, new_email, status,
                                                      requested_at)
                    VALUES (?, ?, ?, ?, ?, 'PENDING', now())
                    """, id, organization, caller.getId(), caller.getEmail(), address);
        } catch (DuplicateKeyException alreadyOpen) {
            throw new DuplicateResourceException("You already have an email change waiting. Cancel it to ask for "
                    + "a different address.");
        }
        changes.record(organization, caller.getId(), REQUESTED, TARGET, id.toString(), null,
                state(caller.getEmail(), address, EmailChangeStatus.PENDING));
        tellSystemAdmins(organization, caller, address, id);
        return read(organization, id);
    }

    /** The caller's own requests in this organization, newest first. */
    @Transactional(readOnly = true)
    public List<EmailChangeRequestDto> mine() {
        Long organization = currentOrganization();
        Long caller = currentUser().getId();
        return jdbc.query("SELECT " + COLUMNS + FROM
                        + "WHERE r.organization_id = ? AND r.user_id = ? ORDER BY r.requested_at DESC, r.id LIMIT 20",
                this::row, organization, caller);
    }

    /** Withdraws the caller's own request while it waits for a decision. */
    @Transactional
    public EmailChangeRequestDto cancel(UUID id) {
        Long organization = currentOrganization();
        Long caller = currentUser().getId();
        Row row = locked(organization, id);
        if (!row.userId().equals(caller)) {
            throw new ResourceNotFoundException("Email change request " + id + " was not found");
        }
        requirePending(row);
        jdbc.update("UPDATE email_change_request SET status = 'CANCELLED', decided_at = now() WHERE id = ?", id);
        changes.record(organization, caller, CANCELLED, TARGET, id.toString(),
                Map.of("status", EmailChangeStatus.PENDING.name()), Map.of("status", EmailChangeStatus.CANCELLED.name()));
        return read(organization, id);
    }

    // --- The System Admin ------------------------------------------------------------------------

    /** The organization's requests, newest first, optionally of one status. */
    @Transactional(readOnly = true)
    public List<EmailChangeRequestDto> list(@Nullable EmailChangeStatus status, PageQuery page) {
        Long organization = currentOrganization();
        long offset = (long) page.getPageNo() * page.getPageSize();
        if (status == null) {
            return jdbc.query("SELECT " + COLUMNS + FROM + "WHERE r.organization_id = ? "
                    + "ORDER BY r.requested_at DESC, r.id LIMIT ? OFFSET ?", this::row,
                    organization, page.getPageSize(), offset);
        }
        return jdbc.query("SELECT " + COLUMNS + FROM + "WHERE r.organization_id = ? AND r.status = ? "
                + "ORDER BY r.requested_at DESC, r.id LIMIT ? OFFSET ?", this::row,
                organization, status.name(), page.getPageSize(), offset);
    }

    /**
     * Approves the request and asks the identity provider for the change, which is made once this
     * commits. Echno's record changes when the provider has it.
     */
    @Transactional
    public EmailChangeRequestDto approve(UUID id) {
        Long organization = currentOrganization();
        Long approver = currentUser().getId();
        Row row = locked(organization, id);
        requirePending(row);
        refuseIfTaken(row.newEmail(), row.userId());
        jdbc.update("""
                UPDATE email_change_request SET status = 'APPROVED', decided_by_user_id = ?, decided_at = now()
                WHERE id = ?
                """, approver, id);
        tasks.changeEmail(id);
        changes.record(organization, approver, APPROVED, TARGET, id.toString(),
                Map.of("status", EmailChangeStatus.PENDING.name()),
                state(row.currentEmail(), row.newEmail(), EmailChangeStatus.APPROVED));
        tellRequester(organization, row.userId(), id, NotificationType.EMAIL_CHANGE_APPROVED,
                "Your sign-in email change was approved",
                "From now on you sign in with " + row.newEmail() + ". The change takes a minute or two to reach "
                        + "the sign-in page.");
        return read(organization, id);
    }

    /** Refuses the request, with a reason the person is told. */
    @Transactional
    public EmailChangeRequestDto reject(UUID id, @Nullable String reason) {
        Long organization = currentOrganization();
        Long approver = currentUser().getId();
        Row row = locked(organization, id);
        requirePending(row);
        String given = reason == null || reason.isBlank() ? null : reason.strip();
        jdbc.update("""
                UPDATE email_change_request SET status = 'REJECTED', decided_by_user_id = ?, decided_at = now(),
                       rejection_reason = ?
                WHERE id = ?
                """, approver, given, id);
        Map<String, Object> after = new HashMap<>(state(row.currentEmail(), row.newEmail(), EmailChangeStatus.REJECTED));
        if (given != null) {
            after.put("reason", given);
        }
        changes.record(organization, approver, REJECTED, TARGET, id.toString(),
                Map.of("status", EmailChangeStatus.PENDING.name()), after);
        tellRequester(organization, row.userId(), id, NotificationType.EMAIL_CHANGE_REJECTED,
                "Your sign-in email change was not approved",
                "Your request to sign in with " + row.newEmail() + " was not approved"
                        + (given == null ? "." : ": " + given) + " You still sign in with " + row.currentEmail() + ".");
        return read(organization, id);
    }

    // --- The identity task -----------------------------------------------------------------------

    @Override
    public void apply(UUID request) {
        Optional<Row> found = byId(request);
        if (found.isEmpty() || found.get().status() != EmailChangeStatus.APPROVED) {
            return;
        }
        Row row = found.get();
        Optional<ExternalUserId> account = userRepository.findById(row.userId()).flatMap(identities::accountOf);
        if (account.isEmpty()) {
            fail(row, "This account has no sign-in provider link, so the address could not be changed there.",
                    true);
            return;
        }
        try {
            provider.changeEmail(account.get(), row.newEmail());
        } catch (EmailUnavailableException taken) {
            fail(row, "The sign-in provider already has another account with this address.", true);
            return;
        }
        // From here the provider holds the new address. A failure below is thrown back to the identity task,
        // which retries the whole call (the provider step repeats harmlessly) and, if it never succeeds,
        // gives up on the request with a notice that does not claim the old address still works.
        inOrganization(row.organizationId(), () -> transaction.executeWithoutResult(status -> {
                int moved = jdbc.update("""
                        UPDATE email_change_request SET status = 'APPLIED', applied_at = now()
                        WHERE id = ? AND status = 'APPROVED'
                        """, request);
                if (moved == 0) {
                    return;
                }
                jdbc.update("UPDATE users_table SET email = ? WHERE id = ?", row.newEmail(), row.userId());
                if (row.currentEmail() != null) {
                    jdbc.update("""
                            UPDATE employee SET email_address = ?
                            WHERE user_id = ? AND lower(email_address) = lower(?)
                            """, row.newEmail(), row.userId(), row.currentEmail());
                }
                changes.record(row.organizationId(), null, APPLIED, TARGET, request.toString(),
                        Map.of("email", nullToEmpty(row.currentEmail())), Map.of("email", row.newEmail()));
            }));
    }

    @Override
    public void giveUp(UUID request, String error) {
        byId(request).filter(row -> row.status() == EmailChangeStatus.APPROVED)
                .ifPresent(row -> fail(row, "The change could not be completed: " + error, false));
    }

    /**
     * @param signInUnchanged true when the provider is known not to have changed the address, so the notice
     *                        can say the old one still works; false when the outcome there is uncertain.
     */
    private void fail(Row row, String reason, boolean signInUnchanged) {
        String kept = reason.length() <= REASON_LENGTH ? reason : reason.substring(0, REASON_LENGTH);
        inOrganization(row.organizationId(), () -> transaction.executeWithoutResult(status -> {
            int moved = jdbc.update("""
                    UPDATE email_change_request SET status = 'FAILED', failure_reason = ?
                    WHERE id = ? AND status = 'APPROVED'
                    """, kept, row.id());
            if (moved == 0) {
                return;
            }
            changes.record(row.organizationId(), null, FAILED, TARGET, row.id().toString(),
                    Map.of("status", EmailChangeStatus.APPROVED.name()),
                    Map.of("status", EmailChangeStatus.FAILED.name(), "reason", kept));
            tellRequester(row.organizationId(), row.userId(), row.id(), NotificationType.EMAIL_CHANGE_FAILED,
                    "Your sign-in email could not be changed",
                    "The change to " + row.newEmail() + " was approved but could not be made. " + kept
                            + (signInUnchanged
                                    ? " You still sign in with " + row.currentEmail() + "."
                                    : " Ask a System Admin to confirm which address you sign in with."));
        }));
        log.warn("Email change {} failed: {}", row.id(), kept);
    }

    // --- Notifications ---------------------------------------------------------------------------

    private void tellSystemAdmins(Long organization, User caller, String address, UUID id) {
        List<Long> ids = roleHolders.acrossOrganization(organization, List.of(AccessRoleHolders.SYSTEM_ADMIN));
        List<Employee> admins = ids.isEmpty() ? List.of() : employees.findAllById(ids).stream()
                .filter(admin -> admin.getUser() == null || !caller.getId().equals(admin.getUser().getId()))
                .toList();
        notifications.deliverToAll(admins, new NotificationDraft(NotificationType.EMAIL_CHANGE_REQUESTED,
                "Sign-in email change to approve",
                bounded(displayName(caller) + " asked to sign in with " + address + " instead of "
                        + caller.getEmail() + "."),
                null, null, ADMIN_PAGE));
    }

    private void tellRequester(Long organization, Long userId, UUID id, NotificationType type, String title,
                               String message) {
        employees.findByUserIdAndOrganizationId(userId, organization).ifPresent(person ->
                notifications.deliver(person, new NotificationDraft(type, title, bounded(message), null, null,
                        PROFILE_PAGE)));
    }

    /** Fits a notice into {@code notification.message}; the full reason stays on the request. */
    private static String bounded(String message) {
        return message.length() <= NOTIFICATION_LENGTH
                ? message
                : message.substring(0, NOTIFICATION_LENGTH - 3) + "...";
    }

    // --- Reading ---------------------------------------------------------------------------------

    private record Row(UUID id, Long userId, @Nullable String userName, @Nullable String currentEmail, String newEmail,
                       EmailChangeStatus status, Instant requestedAt, @Nullable Long decidedByUserId,
                       @Nullable String decidedByName, @Nullable Instant decidedAt, @Nullable String rejectionReason,
                       @Nullable Instant appliedAt, @Nullable String failureReason, Long organizationId) {

        EmailChangeRequestDto dto() {
            return new EmailChangeRequestDto(id, userId, userName, currentEmail, newEmail, status, requestedAt,
                    decidedByUserId, decidedByName, decidedAt, rejectionReason, appliedAt, failureReason);
        }
    }

    private EmailChangeRequestDto row(ResultSet rs, int index) throws SQLException {
        return raw(rs, index).dto();
    }

    private Row raw(ResultSet rs, int index) throws SQLException {
        return new Row(rs.getObject("id", UUID.class), rs.getLong("user_id"), rs.getString("user_name"),
                rs.getString("current_email"), rs.getString("new_email"),
                EmailChangeStatus.valueOf(rs.getString("status")), instant(rs.getTimestamp("requested_at")),
                rs.getObject("decided_by_user_id", Long.class), rs.getString("decided_by_name"),
                instant(rs.getTimestamp("decided_at")), rs.getString("rejection_reason"),
                instant(rs.getTimestamp("applied_at")), rs.getString("failure_reason"),
                rs.getLong("organization_id"));
    }

    private EmailChangeRequestDto read(Long organization, UUID id) {
        return jdbc.query("SELECT " + COLUMNS + FROM + "WHERE r.organization_id = ? AND r.id = ?",
                        this::row, organization, id).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Email change request " + id + " was not found"));
    }

    private Row locked(Long organization, UUID id) {
        jdbc.query("SELECT id FROM email_change_request WHERE organization_id = ? AND id = ? FOR UPDATE",
                (rs, index) -> rs.getObject(1), organization, id);
        return jdbc.query("SELECT " + COLUMNS + FROM + "WHERE r.organization_id = ? AND r.id = ?",
                        this::raw, organization, id).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Email change request " + id + " was not found"));
    }

    private Optional<Row> byId(UUID id) {
        return jdbc.query("SELECT " + COLUMNS + FROM + "WHERE r.id = ?", this::raw, id).stream().findFirst();
    }

    // --- Helpers ---------------------------------------------------------------------------------

    private static void requirePending(Row row) {
        if (row.status() != EmailChangeStatus.PENDING) {
            throw new InvalidRequestException("This request is " + row.status() + " and no longer waits for a decision");
        }
    }

    private void refuseIfTaken(String address, Long owner) {
        Integer taken = jdbc.queryForObject(
                "SELECT count(*) FROM users_table WHERE lower(email) = ? AND id <> ?", Integer.class, address, owner);
        if (taken != null && taken > 0) {
            throw new DuplicateResourceException(UNAVAILABLE);
        }
        Integer waiting = jdbc.queryForObject("""
                SELECT count(*) FROM email_change_request
                WHERE new_email = ? AND user_id <> ? AND status IN ('PENDING', 'APPROVED')
                """, Integer.class, address, owner);
        if (waiting != null && waiting > 0) {
            throw new DuplicateResourceException(UNAVAILABLE);
        }
    }

    private Long currentOrganization() {
        Long organization = TenantContext.getCurrentOrgId();
        if (organization == null) {
            throw new InvalidRequestException("An email change needs an organization");
        }
        return organization;
    }

    private User currentUser() {
        User user = users.getCurrentUser();
        if (user == null) {
            throw new AccessDeniedException("No signed-in user");
        }
        return user;
    }

    /** Runs with the request's organization as the tenant, which the worker thread has none of. */
    private static void inOrganization(Long organization, Runnable work) {
        Long previous = TenantContext.getCurrentOrgId();
        TenantContext.setCurrentOrgId(organization);
        try {
            work.run();
        } finally {
            if (previous == null) {
                TenantContext.clear();
            } else {
                TenantContext.setCurrentOrgId(previous);
            }
        }
    }

    private static Map<String, Object> state(@Nullable String from, String to, EmailChangeStatus status) {
        return Map.of("currentEmail", nullToEmpty(from), "newEmail", to, "status", status.name());
    }

    private static String displayName(User user) {
        return user.getName() == null || user.getName().isBlank() ? String.valueOf(user.getEmail()) : user.getName();
    }

    private static String nullToEmpty(@Nullable String value) {
        return value == null ? "" : value;
    }

    @Nullable
    private static Instant instant(@Nullable Timestamp value) {
        return value == null ? null : value.toInstant();
    }

    static String normalized(String email) {
        return email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
    }
}
