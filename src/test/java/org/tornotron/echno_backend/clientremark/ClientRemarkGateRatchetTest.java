package org.tornotron.echno_backend.clientremark;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Controller;
import org.springframework.util.ReflectionUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.tornotron.echno_backend.clientremark.service.ClientRemarkGate;

/**
 * Ratchet on the client-remark gate: every write handler on a task, an inspection or a bill is either
 * guarded, and reaches {@link ClientRemarkGate#requireNoOpenRemark} through its call graph, or listed as
 * exempt with the reason.
 *
 * <p>A new write handler under one of the items' paths fails the first check until it is placed on one
 * of the lists, and a guarded handler whose service stops asking the gate fails the second. The call
 * graph is followed through the application's own classes only, a few calls deep, which is as far as a
 * handler, its service and a helper go.
 *
 * <p>Known limits. Reaching the gate anywhere in the graph counts, whichever branch the call sits on
 * and whatever item id it is given; the tests of each service pin the branch and the id. And the gate
 * passes a write made with no tenant in context (schedulers, provider webhooks), which no handler
 * here is: every one runs inside a request that sets its tenant.
 */
@AnalyzeClasses(
        packages = "org.tornotron.echno_backend",
        importOptions = ImportOption.DoNotIncludeTests.class)
class ClientRemarkGateRatchetTest {

    private static final String ROOT = "org.tornotron.echno_backend.";
    private static final int DEPTH = 6;

    /** The write paths that act on an existing task, inspection or bill, or add to one. */
    private static final List<Pattern> ITEM_PATHS = List.of(
            Pattern.compile("^/api/v1/tasks(/web)?(/.*)?$"),
            Pattern.compile("^/api/v1/inspections(/web)?/\\{id\\}(/.*)?$"),
            Pattern.compile("^/api/v1/inspections(/web)?/defects/.*$"),
            Pattern.compile("^/api/v1/ncrs(/web)?$"),
            Pattern.compile("^/api/v1/ncrs(/web)?/\\{(id|ncrId)\\}(/.*)?$"),
            Pattern.compile("^/api/v1/inspections(/web)?/reinspections/.*$"),
            Pattern.compile("^/api/v1/inspections(/web)?/observations/(\\{id\\}/review|review-batch)$"),
            Pattern.compile("^/api/v1/issues/comments(/web)?(/.*)?$"),
            Pattern.compile("^/api/v1/contract-billing(/web)?/(bills/\\{id\\}|bill-payments/\\{paymentId\\})(/.*)?$"),
            Pattern.compile("^/api/v1/attachment(/web)?/.*$"),
            Pattern.compile("^/api/v1/issues(/web)?(/\\{id\\})?$"),
            Pattern.compile("^/api/v1/material-consumptions(/web)?$"));

    /** Handlers that must reach the gate. */
    static final Set<String> GUARDED = new TreeSet<>();

    /** Handlers under the items' paths that do not, and why. */
    static final Map<String, String> EXEMPT = new TreeMap<>();

    static {
        // Tasks: an update carries fields, progress, status and attachments; a batch and a delete too.
        guarded("PATCH", "/api/v1/tasks/web/{id}");
        twins("PATCH", "/api/v1/tasks", "/batch");
        twins("DELETE", "/api/v1/tasks", "/{id}");
        twinsExempt("POST", "/api/v1/tasks", "", "creates a task, which has no remark yet");

        // Inspections: the record, its check points, photos, annotations and evidence.
        for (String[] write : new String[][] {
                {"PUT", "/{id}"},
                {"PATCH", "/{id}/check-items/{itemId}"},
                {"POST", "/{id}/photos/presign"},
                {"POST", "/{id}/check-items/{itemId}/photos"},
                {"DELETE", "/{id}/check-items/{itemId}/photos"},
                {"POST", "/{id}/defects/{defectId}/photos"},
                {"DELETE", "/{id}/defects/{defectId}/photos"},
                {"PUT", "/{id}/annotations"},
                {"POST", "/{id}/evidence"},
                {"POST", "/{id}/evidence/presign"},
                {"POST", "/{id}/evidence/register"},
                {"DELETE", "/{id}/evidence/{attachmentId}"}}) {
            twins(write[0], "/api/v1/inspections", write[1]);
        }
        // A reinspection of one of the inspection's defects, and an NCR raised from it, are added to it.
        twins("POST", "/api/v1/inspections", "/defects/{defectId}/reinspections");
        twins("POST", "/api/v1/ncrs", "");
        // Every step of an NCR raised from an inspection, and the reinspections of it, change that
        // inspection: they are held with it.
        for (String step : new String[] {"/assign", "/corrective-action-complete", "/verify", "/reject",
                "/reopen", "/close"}) {
            twins("POST", "/api/v1/ncrs", "/{id}" + step);
        }
        twins("POST", "/api/v1/ncrs", "/{ncrId}/reinspections");
        twins("POST", "/api/v1/inspections", "/reinspections/{id}/outcome");
        // A reviewed observation's outcome lands on its inspection: a check-item result, a defect.
        twins("POST", "/api/v1/inspections", "/observations/{id}/review");
        twins("POST", "/api/v1/inspections", "/observations/review-batch");

        // Bills: every step of the chain, notes, documents, and raising, signing and recording a payment.
        for (String[] write : new String[][] {
                {"PUT", "/bills/{id}"},
                {"POST", "/bills/{id}/submit"},
                {"POST", "/bills/{id}/cancel"},
                {"PUT", "/bills/{id}/measurement"},
                {"POST", "/bills/{id}/verify"},
                {"POST", "/bills/{id}/return"},
                {"PUT", "/bills/{id}/adjustments"},
                {"POST", "/bills/{id}/certify"},
                {"POST", "/bills/{id}/approve"},
                {"POST", "/bills/{id}/notes"},
                {"POST", "/bills/{id}/documents/presign"},
                {"POST", "/bills/{id}/documents/register"},
                {"DELETE", "/bills/{id}/documents/{attachmentId}"},
                {"POST", "/bills/{id}/payments"},
                {"POST", "/bill-payments/{paymentId}/authorize"},
                {"POST", "/bill-payments/{paymentId}/record"}}) {
            twins(write[0], "/api/v1/contract-billing", write[1]);
        }
        twinsExempt("POST", "/api/v1/contract-billing", "/bill-payments/{paymentId}/reject",
                "rejecting a payment only stops money, which is what a remark on the bill would ask for");
        twinsExempt("POST", "/api/v1/contract-billing", "/bill-payments/{paymentId}/sync",
                "asks the payment provider what the bank did; it records a fact, not a staff change");

        // Files filed through the attachment API: a task's are held in AttachmentService.
        for (String[] write : new String[][] {
                {"POST", "/entity-id/{entityId}/entity-type/{entityType}"},
                {"POST", "/entityId/{entityId}/entityType/{entityType}"},
                {"POST", "/presign/entity-id/{entityId}/entity-type/{entityType}"},
                {"POST", "/presign/entityId/{entityId}/entityType/{entityType}"},
                {"POST", "/register/entity-id/{entityId}/entity-type/{entityType}"},
                {"POST", "/register/entityId/{entityId}/entityType/{entityType}"},
                {"DELETE", "/attachment-id/{attachmentId}"},
                {"DELETE", "/attachmentId/{attachmentId}"}}) {
            twins(write[0], "/api/v1/attachment", write[1]);
        }
        // A file's document details and its client sharing change the record the file is on.
        for (String path : new String[] {"/attachment-id/{attachmentId}/document",
                "/attachment-id/{attachmentId}/sharing", "/attachmentId/{attachmentId}/sharing"}) {
            twins("PATCH", "/api/v1/attachment", path);
        }

        // Issues are a task's comment thread: raising one against a task, or moving one onto it.
        twins("POST", "/api/v1/issues", "");
        twins("PATCH", "/api/v1/issues", "/{id}");
        twinsExempt("DELETE", "/api/v1/issues", "/{id}",
                "removes an issue; the task it was raised against is not added to or changed");
        // A comment on an issue adds to its task's thread; correcting one's own changes it.
        twins("POST", "/api/v1/issues/comments", "");
        guarded("PATCH", "/api/v1/issues/comments/web/{id}");
        twinsExempt("DELETE", "/api/v1/issues/comments", "/{id}",
                "removes a comment; like deleting an issue, nothing is added to or changed on the task");

        // Material drawn against a task is added to the task.
        twins("POST", "/api/v1/material-consumptions", "");
    }

    private static void guarded(String verb, String path) {
        GUARDED.add(verb + " " + path);
    }

    private static void twins(String verb, String base, String tail) {
        guarded(verb, base + "/web" + tail);
        guarded(verb, base + tail);
    }

    private static void twinsExempt(String verb, String base, String tail, String reason) {
        EXEMPT.put(verb + " " + base + "/web" + tail, reason);
        EXEMPT.put(verb + " " + base + tail, reason);
    }

    @ArchTest
    static void everyWriteOnAnItemIsListed(JavaClasses classes) {
        Set<String> found = writeHandlers(classes).keySet();
        Set<String> listed = new TreeSet<>(GUARDED);
        listed.addAll(EXEMPT.keySet());

        Set<String> unlisted = new TreeSet<>(found);
        unlisted.removeAll(listed);
        Set<String> stale = new TreeSet<>(listed);
        stale.removeAll(found);

        assertThat(unlisted)
                .as("write handlers on a task, inspection or bill that are on neither list in "
                        + "ClientRemarkGateRatchetTest: guard them with ClientRemarkGate, or list them as exempt "
                        + "with the reason")
                .isEmpty();
        assertThat(stale)
                .as("handlers listed in ClientRemarkGateRatchetTest that no longer exist; remove them")
                .isEmpty();
    }

    @ArchTest
    static void everyGuardedHandlerReachesTheGate(JavaClasses classes) {
        Map<String, JavaMethod> handlers = writeHandlers(classes);
        Set<String> missing = new TreeSet<>();
        for (String key : GUARDED) {
            JavaMethod handler = handlers.get(key);
            if (handler != null && !reachesGate(handler)) {
                missing.add(key + " (" + handler.getFullName() + ")");
            }
        }
        assertThat(missing)
                .as("guarded handlers whose call graph never reaches ClientRemarkGate.requireNoOpenRemark")
                .isEmpty();
    }

    /** The check must tell a guarded handler from one that is not, or a pass proves nothing. */
    @ArchTest
    static void theCallGraphTellsAGuardedHandlerFromAnUnguardedOne(JavaClasses classes) {
        Map<String, JavaMethod> handlers = writeHandlers(classes);
        assertThat(reachesGate(handlers.get("PUT /api/v1/inspections/web/{id}"))).isTrue();
        assertThat(reachesGate(handlers.get("POST /api/v1/contract-billing/web/bill-payments/{paymentId}/reject")))
                .isFalse();
    }

    // ---------------------------------------------------------------------------------------

    /** Every write handler under the items' paths, by verb and path, with the method that answers it. */
    private static Map<String, JavaMethod> writeHandlers(JavaClasses classes) {
        Map<String, JavaMethod> handlers = new LinkedHashMap<>();
        for (JavaClass javaClass : classes) {
            if (!javaClass.isMetaAnnotatedWith(Controller.class)) {
                continue;
            }
            Class<?> controller = javaClass.reflect();
            RequestMapping base = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
            for (Method method : ReflectionUtils.getUniqueDeclaredMethods(controller)) {
                RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (mapping == null) {
                    continue;
                }
                for (RequestMethod verb : mapping.method()) {
                    if (verb == RequestMethod.GET || verb == RequestMethod.HEAD || verb == RequestMethod.OPTIONS) {
                        continue;
                    }
                    for (String path : pathsOf(base, mapping)) {
                        if (ITEM_PATHS.stream().anyMatch(pattern -> pattern.matcher(path).matches())) {
                            handlers.put(verb.name() + " " + path, javaMethod(classes, method));
                        }
                    }
                }
            }
        }
        return handlers;
    }

    private static JavaMethod javaMethod(JavaClasses classes, Method method) {
        return classes.get(method.getDeclaringClass()).getMethod(method.getName(), method.getParameterTypes());
    }

    private static boolean reachesGate(JavaMethod start) {
        Deque<JavaMethod> queue = new ArrayDeque<>();
        Map<JavaMethod, Integer> depth = new HashMap<>();
        queue.add(start);
        depth.put(start, 0);
        Set<JavaMethod> seen = new HashSet<>();
        while (!queue.isEmpty()) {
            JavaMethod method = queue.poll();
            if (!seen.add(method) || depth.get(method) > DEPTH) {
                continue;
            }
            for (JavaMethodCall call : method.getMethodCallsFromSelf()) {
                if (call.getTargetOwner().isEquivalentTo(ClientRemarkGate.class)
                        && call.getName().equals("requireNoOpenRemark")) {
                    return true;
                }
                if (!call.getTargetOwner().getName().startsWith(ROOT)) {
                    continue;
                }
                Optional<JavaMethod> target = call.getTarget().resolveMember();
                target.filter(next -> !depth.containsKey(next)).ifPresent(next -> {
                    depth.put(next, depth.get(method) + 1);
                    queue.add(next);
                });
            }
        }
        return false;
    }

    private static Set<String> pathsOf(RequestMapping base, RequestMapping mapping) {
        Set<String> paths = new LinkedHashSet<>();
        for (String head : declaredPaths(base)) {
            for (String tail : declaredPaths(mapping)) {
                paths.add(normalise(head + "/" + tail));
            }
        }
        return paths;
    }

    private static List<String> declaredPaths(RequestMapping mapping) {
        if (mapping == null || mapping.path().length == 0) {
            return List.of("");
        }
        return List.of(mapping.path());
    }

    private static String normalise(String path) {
        String collapsed = path.replaceAll("/{2,}", "/");
        if (collapsed.length() > 1 && collapsed.endsWith("/")) {
            collapsed = collapsed.substring(0, collapsed.length() - 1);
        }
        return collapsed.startsWith("/") ? collapsed : "/" + collapsed;
    }
}
