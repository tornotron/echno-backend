package org.tornotron.echno_backend.invitation;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.tornotron.echno_backend.common.exception.DuplicateResourceException;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.pagination.PageQuery;
import org.tornotron.echno_backend.common.service.CurrentEmployeeService;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.dto.EmployeeJoinOrgDto;
import org.tornotron.echno_backend.employee.enums.EmployeeStatus;
import org.tornotron.echno_backend.invitation.InvitationSheet.Line;
import org.tornotron.echno_backend.invitation.dto.BulkInvitationImportDto;
import org.tornotron.echno_backend.invitation.dto.BulkInvitationImportStatus;
import org.tornotron.echno_backend.invitation.dto.BulkInvitationOutcome;
import org.tornotron.echno_backend.invitation.dto.BulkInvitationPreviewDto;
import org.tornotron.echno_backend.invitation.dto.BulkInvitationPreviewRowDto;
import org.tornotron.echno_backend.invitation.dto.BulkInvitationRequestDto;
import org.tornotron.echno_backend.invitation.dto.BulkInvitationResultDto;
import org.tornotron.echno_backend.invitation.dto.BulkInvitationResultRowDto;
import org.tornotron.echno_backend.invitation.dto.BulkInvitationRowDto;
import org.tornotron.echno_backend.invitation.dto.BulkInvitationRowStatus;
import org.tornotron.echno_backend.invitation.dto.InvitationDto;
import org.tornotron.echno_backend.invitation.dto.InvitationRoleDto;
import org.tornotron.echno_backend.modules.access.api.AccessRoleAssignments;
import org.tornotron.echno_backend.user.User;
import org.tornotron.echno_backend.user.UserContextService;

import java.io.IOException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Invites a list of people uploaded as a sheet, in two steps. The preview reads the sheet and says, row
 * by row, who can be invited and what is wrong with the rest; it writes nothing. The confirm takes the
 * rows back, checks each again by the same rules, and invites the ready ones through
 * {@link InvitationService#inviteListed}, the path a single invitation takes: the same record, the same
 * audit entry, and the same queued request that has the identity provider (Keycloak or WorkOS) send the
 * link after the row commits. Nothing here creates an account.
 *
 * <p>Each row is its own transaction, so a list of 500 holds no long transaction and one failed row
 * does not undo the others. A confirm repeated after a timeout sends nothing twice: a row sent the first
 * time now has an open invitation, the unique index on open invitations refuses a second one, and the
 * row is reported as already invited.
 *
 * <p>Each confirm leaves one record in {@code bulk_invitation_import}: who sent it, when, from which file,
 * and how its rows went. The record is written after the rows, in a transaction of its own.
 */
@Slf4j
@Service
public class BulkInvitationService {

    static final int MAX_NAME = 100;
    static final int MIN_DESIGNATION = 3;
    static final int MAX_DESIGNATION = 50;
    static final int MAX_EMAIL = 320;
    static final int MAX_FILE_NAME = 255;

    /** The address rule the web form applies: something, an @, something, a dot, something; no spaces. */
    private static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    /** After spaces, dashes, dots and brackets are removed: an optional + and 7 to 15 digits (E.164 allows 15). */
    private static final Pattern PHONE = Pattern.compile("^\\+?\\d{7,15}$");
    private static final Pattern PHONE_SEPARATORS = Pattern.compile("[\\s\\-.()]");
    /**
     * Control and format characters: the line breaks and tabs that would break a CSV or a log line, and
     * the invisible direction marks that can make a name read as something else.
     */
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cc}\\p{Cf}]");

    private final InvitationService invitations;
    private final AccessRoleAssignments assignments;
    private final UserContextService users;
    private final CurrentEmployeeService currentEmployee;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate readOnly;
    private final TransactionTemplate writing;

    public BulkInvitationService(InvitationService invitations, AccessRoleAssignments assignments,
                                 UserContextService users, CurrentEmployeeService currentEmployee, JdbcTemplate jdbc,
                                 PlatformTransactionManager transactions) {
        this.invitations = invitations;
        this.assignments = assignments;
        this.users = users;
        this.currentEmployee = currentEmployee;
        this.jdbc = jdbc;
        this.readOnly = new TransactionTemplate(transactions);
        this.readOnly.setReadOnly(true);
        this.writing = new TransactionTemplate(transactions);
    }

    /** One row with what was found wrong with it, or why it is skipped. */
    record Checked(Line line, @Nullable String email, @Nullable String phone, BulkInvitationRowStatus status,
                   List<String> errors) {
    }

    // --- Preview ---------------------------------------------------------------------------------

    /** Reads the sheet and checks every row. Writes nothing. */
    public BulkInvitationPreviewDto preview(MultipartFile file) {
        Long organization = currentOrganization();
        if (file == null || file.isEmpty()) {
            throw new InvalidRequestException("Choose an Excel file (.xlsx) or a CSV file to upload");
        }
        if (file.getSize() > InvitationSheet.MAX_FILE_BYTES) {
            throw new InvalidRequestException("The file is larger than 2 MB");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new InvalidRequestException("The uploaded file could not be read");
        }
        InvitationSheet.Result read = InvitationSheet.read(bytes, file.getOriginalFilename());
        List<Checked> checked = readOnly.execute(status -> check(organization, read.lines()));
        List<BulkInvitationPreviewRowDto> rows = checked.stream().map(row -> new BulkInvitationPreviewRowDto(
                row.line().rowNumber(), row.line().name(), row.email(), row.line().designation(), row.phone(),
                row.status(), row.errors())).toList();
        return new BulkInvitationPreviewDto(read.sheetName(), rows, read.fileErrors(),
                count(checked, BulkInvitationRowStatus.READY), count(checked, BulkInvitationRowStatus.INVALID),
                count(checked, BulkInvitationRowStatus.ALREADY_MEMBER)
                        + count(checked, BulkInvitationRowStatus.ALREADY_INVITED),
                InvitationSheet.MAX_ROWS);
    }

    // --- Confirm ---------------------------------------------------------------------------------

    /**
     * Invites the ready rows, each in its own transaction, and reports every row. The role and the
     * reporting manager are checked once for the whole list, before anything is sent: a role the caller
     * may not give refuses the whole list, as it would refuse a single invitation.
     *
     * <p>Deliberately not transactional: see the class comment.
     */
    public BulkInvitationResultDto invite(BulkInvitationRequestDto request) {
        Long organization = currentOrganization();
        List<InvitationRoleDto> roles = request.roleId() == null ? List.of()
                : List.of(new InvitationRoleDto(request.roleId(), null));
        record Prepared(Long manager, List<Checked> rows, @Nullable Long invitedBy) {
        }
        Prepared prepared = readOnly.execute(status -> {
            roles.forEach(role -> assignments.checkAssignable(role.roleId(), role.projectId()));
            Long manager = request.managerId() != null ? request.managerId() : callerAsManager();
            invitations.requireActiveManager(organization, manager);
            List<Line> lines = request.rows().stream().map(BulkInvitationService::line).toList();
            return new Prepared(manager, check(organization, lines), users.getCurrentUserId());
        });

        List<BulkInvitationResultRowDto> results = new ArrayList<>();
        int sent = 0;
        int skipped = 0;
        int failed = 0;
        for (Checked row : prepared.rows()) {
            BulkInvitationResultRowDto result = switch (row.status()) {
                case INVALID -> result(row, BulkInvitationOutcome.FAILED, null, row.errors());
                case ALREADY_MEMBER -> result(row, BulkInvitationOutcome.ALREADY_MEMBER, null, row.errors());
                case ALREADY_INVITED -> result(row, BulkInvitationOutcome.ALREADY_INVITED, null, row.errors());
                case READY -> send(organization, row, roles, prepared.manager(), prepared.invitedBy());
            };
            switch (result.outcome()) {
                case SENT -> sent++;
                case FAILED -> failed++;
                default -> skipped++;
            }
            results.add(result);
        }
        log.info("Bulk invitation in organization {}: {} sent, {} skipped, {} failed", organization, sent, skipped,
                failed);
        recordImport(organization, prepared.invitedBy(), fileName(request.fileName()), results.size(), sent, failed,
                skipped);
        return new BulkInvitationResultDto(results, sent, skipped, failed);
    }

    /**
     * Records the confirm in the import history. The invitations are already committed by now, so a
     * history row that cannot be written is logged and the outcome is still returned: failing here would
     * tell the sender the list was not sent when it was.
     */
    private void recordImport(Long organization, @Nullable Long uploadedBy, @Nullable String fileName, int total,
                              int sent, int failed, int skipped) {
        BulkInvitationImportStatus status = failed > 0 ? BulkInvitationImportStatus.PARTIAL
                : BulkInvitationImportStatus.COMPLETED;
        try {
            writing.executeWithoutResult(tx -> jdbc.update("""
                    INSERT INTO bulk_invitation_import (id, organization_id, uploaded_by, uploaded_at, file_name,
                                                        total_rows, sent_count, failed_count, skipped_count, status)
                    VALUES (?, ?, ?, now(), ?, ?, ?, ?, ?, ?)
                    """, UUID.randomUUID(), organization, uploadedBy, fileName, total, sent, failed, skipped,
                    status.name()));
        } catch (RuntimeException e) {
            log.error("Bulk invitation in organization {} was sent but its import record could not be written: {}",
                    organization, e.getMessage());
        }
    }

    /**
     * The file name as the import history keeps it: the last part of any path (a browser may send a full
     * Windows path), without control characters, trimmed, and at most {@value #MAX_FILE_NAME} characters.
     * Blank becomes absent.
     */
    @Nullable
    static String fileName(@Nullable String raw) {
        if (raw == null) {
            return null;
        }
        String name = raw.substring(Math.max(raw.lastIndexOf('/'), raw.lastIndexOf('\\')) + 1);
        name = CONTROL.matcher(name).replaceAll("").strip();
        if (name.length() > MAX_FILE_NAME) {
            int end = Character.isHighSurrogate(name.charAt(MAX_FILE_NAME - 1)) ? MAX_FILE_NAME - 1 : MAX_FILE_NAME;
            name = name.substring(0, end).strip();
        }
        return name.isEmpty() ? null : name;
    }

    // --- History ---------------------------------------------------------------------------------

    /** The organization's confirmed lists, newest first. */
    public Page<BulkInvitationImportDto> imports(PageQuery page) {
        Long organization = currentOrganization();
        return readOnly.execute(status -> {
            Long total = jdbc.queryForObject("SELECT count(*) FROM bulk_invitation_import WHERE organization_id = ?",
                    Long.class, organization);
            List<BulkInvitationImportDto> rows = jdbc.query("""
                    SELECT b.id, b.uploaded_at, b.uploaded_by, COALESCE(NULLIF(u.name, ''), u.email) AS uploaded_by_name,
                           b.file_name, b.total_rows, b.sent_count, b.failed_count, b.skipped_count, b.status
                    FROM bulk_invitation_import b LEFT JOIN users_table u ON u.id = b.uploaded_by
                    WHERE b.organization_id = ?
                    ORDER BY b.uploaded_at DESC, b.id
                    LIMIT ? OFFSET ?
                    """, BulkInvitationService::importRow, organization, page.getPageSize(),
                    (long) page.getPageNo() * page.getPageSize());
            return new PageImpl<>(rows, PageRequest.of(page.getPageNo(), page.getPageSize()),
                    total == null ? 0 : total);
        });
    }

    private static BulkInvitationImportDto importRow(ResultSet rs, int rowNumber) throws SQLException {
        Timestamp at = rs.getTimestamp("uploaded_at");
        Long uploadedBy = rs.getObject("uploaded_by", Long.class);
        return new BulkInvitationImportDto(rs.getObject("id", UUID.class), at.toInstant(),
                uploadedBy, rs.getString("uploaded_by_name"), rs.getString("file_name"),
                rs.getInt("total_rows"), rs.getInt("sent_count"), rs.getInt("failed_count"),
                rs.getInt("skipped_count"), BulkInvitationImportStatus.valueOf(rs.getString("status")));
    }

    private BulkInvitationResultRowDto send(Long organization, Checked row, List<InvitationRoleDto> roles,
                                            @Nullable Long manager, @Nullable Long invitedBy) {
        EmployeeJoinOrgDto details = EmployeeJoinOrgDto.builder()
                .employeeName(row.line().name())
                .email(row.email())
                .designation(row.line().designation())
                .phone(row.phone())
                .managerId(manager)
                .build();
        try {
            InvitationDto created = invitations.inviteListed(organization, row.email(), roles, details, invitedBy);
            return result(row, BulkInvitationOutcome.SENT, created, List.of());
        } catch (DuplicateResourceException taken) {
            // Invited or joined since the list was checked, or a repeated confirm.
            return invitations.isEmployee(organization, row.email())
                    ? result(row, BulkInvitationOutcome.ALREADY_MEMBER, null, List.of(ALREADY_MEMBER))
                    : result(row, BulkInvitationOutcome.ALREADY_INVITED, null, List.of(ALREADY_INVITED));
        } catch (RuntimeException e) {
            log.warn("Bulk invitation row {} in organization {} could not be recorded: {}", row.line().rowNumber(),
                    organization, e.getMessage());
            return result(row, BulkInvitationOutcome.FAILED, null,
                    List.of("The invitation could not be recorded. Try this row again."));
        }
    }

    private static BulkInvitationResultRowDto result(Checked row, BulkInvitationOutcome outcome,
                                                     @Nullable InvitationDto created, List<String> errors) {
        return new BulkInvitationResultRowDto(row.line().rowNumber(), row.email(), outcome,
                created == null ? null : created.id(), errors);
    }

    /** The caller, when an active employee here: the reporting manager a list gets when none is named. */
    @Nullable
    private Long callerAsManager() {
        return currentEmployee.currentEmployee()
                .filter(employee -> employee.getStatus() == EmployeeStatus.active)
                .map(Employee::getId)
                .orElse(null);
    }

    private static Line line(BulkInvitationRowDto row) {
        return new Line(row.rowNumber(), InvitationSheet.blankToNull(row.name()),
                InvitationSheet.blankToNull(row.email()), InvitationSheet.blankToNull(row.designation()),
                InvitationSheet.blankToNull(row.phone()));
    }

    // --- Checking --------------------------------------------------------------------------------

    static final String ALREADY_MEMBER = "Already an employee of this organization.";
    static final String ALREADY_INVITED = "Already has an open invitation to this organization.";

    /**
     * Checks every row on its own, then the addresses against each other, then against the
     * organization's employees and open invitations, read in one query each.
     */
    List<Checked> check(Long organization, List<Line> lines) {
        String own = callerEmail();
        List<List<String>> errors = new ArrayList<>();
        List<String> emails = new ArrayList<>();
        List<String> phones = new ArrayList<>();
        Map<String, Integer> firstRow = new HashMap<>();
        for (Line line : lines) {
            List<String> problems = new ArrayList<>();
            if (line.name() == null) {
                problems.add("Name is empty.");
            } else if (line.name().length() > MAX_NAME) {
                problems.add("Name is longer than " + MAX_NAME + " characters.");
            }
            String email = line.email() == null ? null : InvitationService.normalized(line.email());
            if (email == null) {
                problems.add("Email is empty.");
            } else if (email.length() > MAX_EMAIL || !EMAIL.matcher(email).matches()) {
                problems.add("\"" + line.email() + "\" is not an email address.");
            } else if (email.equals(own)) {
                problems.add("This is your own address.");
            } else {
                Integer earlier = firstRow.putIfAbsent(email, line.rowNumber());
                if (earlier != null) {
                    problems.add("The same email as row " + earlier + ".");
                }
            }
            if (line.designation() != null && (line.designation().length() < MIN_DESIGNATION
                    || line.designation().length() > MAX_DESIGNATION)) {
                problems.add("Designation must be " + MIN_DESIGNATION + " to " + MAX_DESIGNATION + " characters.");
            }
            String phone = line.phone() == null ? null : PHONE_SEPARATORS.matcher(line.phone()).replaceAll("");
            if (phone != null && !PHONE.matcher(phone).matches()) {
                problems.add("Phone \"" + line.phone() + "\" is not a phone number: use 7 to 15 digits, "
                        + "optionally after a +.");
            }
            errors.add(problems);
            emails.add(email);
            phones.add(phone);
        }

        Set<String> candidates = new HashSet<>();
        for (int i = 0; i < lines.size(); i++) {
            if (errors.get(i).isEmpty()) {
                candidates.add(emails.get(i));
            }
        }
        Set<String> members = members(organization, candidates);
        Set<String> invited = openInvitations(organization, candidates);

        List<Checked> out = new ArrayList<>(lines.size());
        for (int i = 0; i < lines.size(); i++) {
            String email = emails.get(i);
            BulkInvitationRowStatus status;
            List<String> problems = errors.get(i);
            if (!problems.isEmpty()) {
                status = BulkInvitationRowStatus.INVALID;
            } else if (members.contains(email)) {
                status = BulkInvitationRowStatus.ALREADY_MEMBER;
                problems = List.of(ALREADY_MEMBER);
            } else if (invited.contains(email)) {
                status = BulkInvitationRowStatus.ALREADY_INVITED;
                problems = List.of(ALREADY_INVITED);
            } else {
                status = BulkInvitationRowStatus.READY;
            }
            out.add(new Checked(lines.get(i), email, phones.get(i), status, List.copyOf(problems)));
        }
        return out;
    }

    private Set<String> members(Long organization, Collection<String> emails) {
        if (emails.isEmpty()) {
            return Set.of();
        }
        List<Object> arguments = new ArrayList<>();
        arguments.add(organization);
        arguments.addAll(emails);
        return new HashSet<>(jdbc.queryForList("""
                SELECT DISTINCT lower(u.email) FROM employee e JOIN users_table u ON u.id = e.user_id
                WHERE e.organization_id = ? AND lower(u.email) IN (%s)
                """.formatted(placeholders(emails.size())), String.class, arguments.toArray()));
    }

    /** Addresses with an invitation still open: pending and not yet past its expiry. */
    private Set<String> openInvitations(Long organization, Collection<String> emails) {
        if (emails.isEmpty()) {
            return Set.of();
        }
        List<Object> arguments = new ArrayList<>();
        arguments.add(organization);
        arguments.addAll(emails);
        return new HashSet<>(jdbc.queryForList("""
                SELECT DISTINCT email FROM invitation
                WHERE organization_id = ? AND status = 'PENDING' AND expires_at > now() AND email IN (%s)
                """.formatted(placeholders(emails.size())), String.class, arguments.toArray()));
    }

    private static String placeholders(int count) {
        return String.join(", ", Collections.nCopies(count, "?"));
    }

    @Nullable
    private String callerEmail() {
        User caller = users.getCurrentUser();
        return caller == null || caller.getEmail() == null ? null : InvitationService.normalized(caller.getEmail());
    }

    private static int count(List<Checked> rows, BulkInvitationRowStatus status) {
        return (int) rows.stream().filter(row -> row.status() == status).count();
    }

    private static Long currentOrganization() {
        Long organization = TenantContext.getCurrentOrgId();
        if (organization == null) {
            throw new InvalidRequestException("An invitation needs an organization");
        }
        return organization;
    }
}
