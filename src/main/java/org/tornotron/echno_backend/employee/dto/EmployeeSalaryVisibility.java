package org.tornotron.echno_backend.employee.dto;

import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.support.RequestContextUtils;
import org.tornotron.echno_backend.common.identity.link.EchnoJwtAuthentication;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.employee.EmployeePatchFieldScope;
import org.tornotron.echno_backend.employee.TeamAccess;

/**
 * Who may read an employee's pay.
 *
 * <p>{@link EmployeeDto} is the record of a colleague, and four of its fields are personal: salary,
 * date of birth, address and phone number. Three of them have an ordinary use on a site. Somebody
 * has to reach a person, somebody has to arrange transport, and some work has an age floor. Pay has
 * no such use, and it is the one field on this record whose readership is a management question
 * rather than an operational one.
 *
 * <p>The line is drawn where the module already draws it. The salary is set through
 * {@code PATCH /employee/web/{id}} by a holder of {@code team:edit} over every employee's record
 * ({@link EmployeePatchFieldScope#PERSONNEL_ACTION}), which the system admin and the HR admin hold from
 * their starting grants; whoever may set it reads it, and nobody else. {@code team:edit} on one's own
 * record, which every employee holds, is not enough, and neither is {@code team:read} across the
 * organization, which the project manager holds for the directory. A custom role given
 * {@code team:edit} over everyone reads pay too, so the edit form never shows such a person an empty
 * salary that a save would then clear. Nothing else moves: date of birth, address and phone number
 * stay visible to every caller the read itself admits, which is what keeps the directory worth
 * having.
 *
 * <p>Date of birth was the field that could have gone either way. It stays because it is used
 * (age-restricted work, birthdays) and because this record already carries a blood group and an
 * emergency contact, which are more sensitive on any honest ranking. Cutting the birth date while
 * leaving those two would be a line drawn nowhere.
 *
 * <p>A person always reads their own pay, whatever role they hold. Both single-record reads carry
 * a self branch and {@code GET /user/web/employees} returns nothing but the caller's own records,
 * so without that clause a person would be handed their own record with their own pay cut out of
 * it.
 *
 * <p>The decision runs while the response is being written, where no bean can be injected, so it
 * finds {@link TeamAccess} through the request's application context and asks once per request:
 * the answer is kept on the request, so a directory page of fifty records asks once. The matrix
 * answers from its cache, and the caller's employee record is read through a repository, which
 * needs no open session. Outside a request, or with no tenant in scope, the answer is no.
 */
final class EmployeeSalaryVisibility {

    /** Where the answer is kept on the request, by organization. */
    private static final String ATTRIBUTE = EmployeeSalaryVisibility.class.getName() + ".";

    private EmployeeSalaryVisibility() {
    }

    /**
     * @param ownerUserId the Echno user whose record is being written
     * @return whether the caller may see that person's pay
     */
    static boolean visibleTo(Long ownerUserId) {
        return isTheCaller(ownerUserId) || callerSetsPay();
    }

    /**
     * Whether the caller holds {@link EmployeePatchFieldScope#PERSONNEL_ACTION} over every employee's
     * record in the organization the request is scoped to.
     */
    private static boolean callerSetsPay() {
        Long organizationId = TenantContext.getCurrentOrgId();
        if (organizationId == null
                || !(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes request)) {
            return false;
        }
        String key = ATTRIBUTE + organizationId;
        if (request.getAttribute(key, RequestAttributes.SCOPE_REQUEST) instanceof Boolean known) {
            return known;
        }
        WebApplicationContext context = RequestContextUtils.findWebApplicationContext(request.getRequest());
        TeamAccess team = context == null ? null : context.getBeanProvider(TeamAccess.class).getIfAvailable();
        boolean answer = team != null && team.acrossOrganization(EmployeePatchFieldScope.PERSONNEL_ACTION);
        request.setAttribute(key, answer, RequestAttributes.SCOPE_REQUEST);
        return answer;
    }

    /**
     * Whether the record belongs to whoever is asking. Compared on the Echno user id, which was
     * resolved when the token was converted and is on the record, so the self branch costs nothing
     * and holds across organizations: {@code GET /user/web/employees} answers with records from every
     * organization the caller belongs to, and only one of them can be the tenant in scope.
     */
    private static boolean isTheCaller(Long ownerUserId) {
        return ownerUserId != null && ownerUserId.equals(EchnoJwtAuthentication.currentUserId());
    }
}
