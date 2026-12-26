package org.tornotron.echno_backend.common.openapi;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Puts a {@code @PreAuthorize} expression into plain words for the API document.
 *
 * <p>The expression is split at its top-level {@code or} and {@code and}, and each part is matched
 * against the forms the guards are written in. A part in none of those forms makes the whole
 * expression untranslatable, so the document never states half of a rule.
 * {@code OpenApiDocumentationTest} fails the build on such a guard.
 */
public final class AccessPhrases {

    private static final String QUOTED = "'([^']*)'";

    private static final List<Atom> ATOMS = List.of(
            atom("permitAll\\(\\)", m -> "no permission (none is checked here)"),
            atom("denyAll\\(\\)", m -> "something no caller has (the operation is closed)"),
            atom("isAuthenticated\\(\\)", m -> "a signed-in user"),
            atom("hasRole\\(" + QUOTED + "\\)", m -> "the `" + m.group(1) + "` role"),
            atom("@access\\.isMember\\(\\)", m -> "membership of the organization"),
            atom("@access\\.can\\(" + QUOTED + ", " + QUOTED + "\\)",
                    m -> "the " + permission(m.group(1), m.group(2)) + " permission"),
            atom("@access\\.canOnAnyProject\\(" + QUOTED + ", " + QUOTED + "\\)",
                    m -> "the " + permission(m.group(1), m.group(2)) + " permission on at least one project"),
            atom("@access\\.canOn\\(#[\\w.]+, " + QUOTED + ", " + QUOTED + "\\)",
                    m -> "the " + permission(m.group(1), m.group(2)) + " permission on this project"),
            atom("@access\\.canIn\\(#[\\w.]+, " + QUOTED + ", " + QUOTED + "\\)",
                    m -> "the " + permission(m.group(1), m.group(2)) + " permission in the named organization"),
            atom("@teamAccess\\.acrossOrganization\\(" + QUOTED + "\\)",
                    m -> "a " + permission("team", m.group(1)) + " grant that covers every employee"),
            atom("@teamAccess\\.allowsFor\\(" + QUOTED + ", #[\\w.]+\\)",
                    m -> "a " + permission("team", m.group(1)) + " grant that covers this employee"),
            atom("@leaveAccess\\.acrossOrganization\\(" + QUOTED + "\\)",
                    m -> "a " + permission("leave", m.group(1)) + " grant that covers every employee"),
            atom("@leaveAccess\\.allowsFor\\(" + QUOTED + ", #[\\w.]+\\)",
                    m -> "a " + permission("leave", m.group(1)) + " grant that covers this employee"),
            atom("@leaveSecurity\\.canViewEmployeeBalances\\(#[\\w.]+\\)",
                    m -> "being the employee, a system or HR administrator, in their management line, "
                            + "or a pending approver of their leave"),
            atom("@orgSecurity\\.isSelfUser\\(#[\\w.]+\\)", m -> "being that user"),
            atom("@orgSecurity\\.isSelfInCurrentTenant\\(#[\\w.]+\\)", m -> "being that employee"),
            atom("@orgSecurity\\.isMemberOfCurrentTenant\\(\\)", m -> "membership of the organization"),
            atom("@orgSecurity\\.isCurrentTenant\\(#[\\w.]+\\)",
                    m -> "the named organization being the one the request is for"),
            atom("@orgSecurity\\.hasOrgRole\\(#[\\w.]+, " + QUOTED + "\\)",
                    m -> "the `" + m.group(1) + "` role in the named organization"),
            atom("@orgSecurity\\.hasAnyOrgRole\\(#[\\w.]+, (.+)\\)",
                    m -> "one of the roles " + roles(m.group(1)) + " in the named organization"),
            atom("@orgSecurity\\.hasAnyOrgRoleForCurrentTenant\\((.+)\\)",
                    m -> "one of the roles " + roles(m.group(1))),
            atom("@orgSecurity\\.isSelfOrHasAnyOrgRole\\(#[\\w.]+, (.+)\\)",
                    m -> "being that employee or holding one of the roles " + roles(m.group(1))),
            atom("@organizationCreation\\.allows\\(authentication\\)",
                    m -> "organization creation being open to the caller"),
            atom("@billingAccess\\.on(Contract|Bill|BoqItem|Rule|Requirement|Payment)\\(#[\\w.]+(?:\\(\\))?, " + QUOTED + "\\)",
                    m -> "the " + permission("progress-bills", m.group(2)) + " permission on "
                            + billingRecord(m.group(1))),
            atom("@inspectionReads\\.mayReadInspection\\(#[\\w.]+\\)",
                    m -> "read access to this inspection's project"),
            atom("@inspectionReads\\.mayReadNcr\\(#[\\w.]+\\)",
                    m -> "read access to this non-conformance report's project"),
            atom("@inspectionReads\\.mayReadReinspection\\(#[\\w.]+\\)",
                    m -> "read access to this reinspection's project"),
            atom("@detectionVisibility\\.maySee\\(#[\\w.]+\\)",
                    m -> "visibility of this observation (machine detections need "
                            + "`inspections:read-detections`)"),
            atom("@inspectionSecurity\\.isObservationProducerMachine\\(\\)",
                    m -> "a machine login in the observation producer role"),
            atom("@inspectionSecurity\\.(?:maySignOffNcr|mayRecordReinspectionOutcome)\\(#[\\w.]+, "
                            + "@access\\.can\\(" + QUOTED + ", " + QUOTED + "\\), "
                            + "@access\\.can\\(" + QUOTED + ", " + QUOTED + "\\)\\)",
                    m -> permission(m.group(1), m.group(2)) + " for a quality matter or "
                            + permission(m.group(3), m.group(4)) + " for a safety matter"));

    private AccessPhrases() {
    }

    /** What the expression asks of the caller, or empty when a part of it has no wording. */
    public static Optional<String> describe(String expression) {
        String trimmed = expression.trim();
        for (String operator : List.of(" or ", " and ")) {
            List<String> parts = splitTopLevel(trimmed, operator);
            if (parts.size() > 1) {
                List<String> phrases = new ArrayList<>();
                for (String part : parts) {
                    Optional<String> phrase = describe(part);
                    if (phrase.isEmpty()) {
                        return Optional.empty();
                    }
                    boolean alternatives = splitTopLevel(unwrap(part.trim()), " or ").size() > 1;
                    phrases.add(" and ".equals(operator) && alternatives
                            ? "(" + phrase.get() + ")" : phrase.get());
                }
                return Optional.of(String.join(operator, phrases));
            }
        }
        String unwrapped = unwrap(trimmed);
        if (!unwrapped.equals(trimmed)) {
            return describe(unwrapped);
        }
        for (Atom atom : ATOMS) {
            Matcher matcher = atom.form().matcher(trimmed);
            if (matcher.matches()) {
                return Optional.of(atom.phrase().apply(matcher));
            }
        }
        return Optional.empty();
    }

    private static String unwrap(String expression) {
        if (expression.startsWith("(") && closingIndex(expression) == expression.length() - 1) {
            return expression.substring(1, expression.length() - 1).trim();
        }
        return expression;
    }

    private static int closingIndex(String expression) {
        int depth = 0;
        for (int i = 0; i < expression.length(); i++) {
            char c = expression.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')' && --depth == 0) {
                return i;
            }
        }
        return -1;
    }

    private static List<String> splitTopLevel(String expression, String operator) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < expression.length(); i++) {
            char c = expression.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            } else if (depth == 0 && expression.startsWith(operator, i)) {
                parts.add(expression.substring(start, i));
                start = i + operator.length();
                i = start - 1;
            }
        }
        parts.add(expression.substring(start));
        return parts;
    }

    private static String permission(String area, String action) {
        return "`" + area + ":" + action + "`";
    }

    /** The project a billing guard asks about, named by the record its path carries. */
    private static String billingRecord(String record) {
        return switch (record) {
            case "Contract" -> "this contract's project";
            case "Bill" -> "this bill's project";
            case "BoqItem" -> "the project of this BOQ item's contract";
            case "Rule" -> "the project of this deduction rule's contract";
            case "Requirement" -> "the project of this milestone requirement's contract";
            default -> "the project of this payment's bill";
        };
    }

    private static String roles(String quotedList) {
        return quotedList.replace('\'', '`');
    }

    private static Atom atom(String form, java.util.function.Function<Matcher, String> phrase) {
        return new Atom(Pattern.compile(form), phrase);
    }

    private record Atom(Pattern form, java.util.function.Function<Matcher, String> phrase) {
    }
}
