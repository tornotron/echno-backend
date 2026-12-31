package org.tornotron.echno_backend.leave;

import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Who may call each Earned Leave endpoint. Deciding an encashment and running the accrual take a
 * balance change, so they need {@code leave:adjust-balances}, which only the system admin and HR
 * admin hold: an employee who may raise their own leave is refused. Saving the rules needs
 * {@code leave-policies:maintain}. A request and an employee's own lists are guarded on that
 * employee, so a grant at own scope does not reach a colleague's.
 */
class EarnedLeaveEndpointGuardTest {

    private static Map<String, String> guards() {
        return Arrays.stream(EarnedLeaveControllerWeb.class.getDeclaredMethods())
                .filter(method -> Modifier.isPublic(method.getModifiers()))
                .filter(method -> method.isAnnotationPresent(GetMapping.class)
                        || method.isAnnotationPresent(PostMapping.class)
                        || method.isAnnotationPresent(PutMapping.class))
                .collect(Collectors.toMap(Method::getName, method -> {
                    PreAuthorize guard = method.getAnnotation(PreAuthorize.class);
                    return guard == null ? "" : guard.value();
                }));
    }

    @Test
    void everyEndpointIsGuarded() {
        assertThat(guards()).hasSize(11).doesNotContainValue("");
    }

    @Test
    void decidingAndRunningTheAccrualNeedTheBalanceAdjustingGrant() {
        Map<String, String> guards = guards();
        for (String endpoint : new String[] {"approveEncashment", "rejectEncashment", "runAccrual"}) {
            assertThat(guards.get(endpoint)).as(endpoint).isEqualTo("@access.can('leave', 'adjust-balances')");
        }
    }

    @Test
    void savingTheRulesNeedsThePolicyMaintainingGrant() {
        assertThat(guards().get("updateSettings")).isEqualTo("@access.can('leave-policies', 'maintain')");
    }

    @Test
    void anEmployeesRecordsAreGuardedOnThatEmployee() {
        Map<String, String> guards = guards();
        assertThat(guards.get("requestEncashment"))
                .contains("@leaveAccess.allowsFor('create', #dto.employeeId)");
        assertThat(guards.get("listEmployeeEncashments")).contains("@leaveAccess.allowsFor('read', #employeeId)");
        assertThat(guards.get("listAccruals")).contains("@leaveAccess.allowsFor('read', #employeeId)");
        assertThat(guards.get("listEncashmentQueue")).contains("@leaveAccess.acrossOrganization('read')");
    }
}
