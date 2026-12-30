package org.tornotron.echno_backend.common.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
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
import org.springframework.core.ResolvableType;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.expression.spel.SpelNode;
import org.springframework.expression.spel.ast.BeanReference;
import org.springframework.expression.spel.ast.CompoundExpression;
import org.springframework.expression.spel.ast.MethodReference;
import org.springframework.expression.spel.ast.OpAnd;
import org.springframework.expression.spel.ast.OpOr;
import org.springframework.expression.spel.ast.StringLiteral;
import org.springframework.expression.spel.standard.SpelExpression;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.util.ReflectionUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.tornotron.echno_backend.common.entity.Attachment;
import org.tornotron.echno_backend.common.entity.AttachmentDto;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.modules.access.api.CallerAccess;
import org.tornotron.echno_backend.modules.access.guard.AccessGuard;
import org.tornotron.echno_backend.search.SearchHit;
import org.tornotron.echno_backend.employee.dto.EmployeeDto;
import org.tornotron.echno_backend.issue.Issue;
import org.tornotron.echno_backend.issue.dto.IssueDto;
import org.tornotron.echno_backend.category.dto.CategoryDto;
import org.tornotron.echno_backend.project.dto.ProjectDto;
import org.tornotron.echno_backend.task.dto.TaskDto;

/**
 * Ratchet on the reader view: every handler a client or owner can call whose response carries an
 * employee record or an issue either reaches {@link ReaderView} through its call graph, or is listed
 * as exempt with the reason.
 *
 * <p>Who can call a handler is read from its {@code @PreAuthorize} expression against the grants the
 * client-or-owner starting role is seeded with: an {@code @access} check passes when the role holds
 * that key at any scope, {@code and} needs every side and {@code or} either, and any other bean check
 * is assumed to pass. That over-counts, which is the safe direction: a handler the client cannot in
 * fact reach only needs listing. What a response carries is read from the handler's declared return
 * type, through its generic arguments and the fields of the application's own types. A handler whose
 * declared type does not say (a wildcard or {@code Object}) is listed by hand.
 */
@AnalyzeClasses(
        packages = "org.tornotron.echno_backend",
        importOptions = ImportOption.DoNotIncludeTests.class)
class ReaderViewRatchetTest {

    private static final String ROOT = "org.tornotron.echno_backend.";
    private static final int DEPTH = 6;
    private static final String CLIENT_OWNER = "cddea2e1-c211-506a-aded-1f1660e0dc20";

    /**
     * What a response may carry that is not for a client as it is, and what narrows each for the
     * caller: people and issues go through {@link ReaderView}; files through the reader view or
     * {@link ClientDocuments}, which keep a client to the shared ones; search hits through the
     * caller's project reach.
     */
    enum Carried {
        PEOPLE_OR_ISSUES(Set.of(EmployeeDto.class, Employee.class, IssueDto.class, Issue.class),
                Set.of(ReaderView.class, ReaderView.Reader.class)),
        FILES(Set.of(AttachmentDto.class, Attachment.class),
                Set.of(ReaderView.class, ReaderView.Reader.class, ClientDocuments.class)),
        SEARCH_HITS(Set.of(SearchHit.class), Set.of(CallerAccess.class, AccessGuard.class));

        final Set<Class<?>> types;
        final Set<Class<?>> narrowedBy;

        Carried(Set<Class<?>> types, Set<Class<?>> narrowedBy) {
            this.types = types;
            this.narrowedBy = narrowedBy;
        }

        boolean narrows(JavaMethodCall call) {
            if (this == SEARCH_HITS) {
                return narrowedBy.stream().anyMatch(type -> call.getTargetOwner().isEquivalentTo(type))
                        && call.getName().equals("projectsReached");
            }
            return narrowedBy.stream().anyMatch(type -> call.getTargetOwner().isEquivalentTo(type));
        }
    }

    /** Client-callable handlers that carry people or issues and do not go through the reader view, and why. */
    static final Map<String, String> EXEMPT = new TreeMap<>();

    /**
     * Client-callable handlers whose declared response type does not say what it carries, with the
     * type they return. Each is then held to the view like a typed one.
     */
    static final Map<String, Class<?>> UNTYPED = new TreeMap<>();

    static {
        EXEMPT.put("GET /api/v1/user/web/employees",
                "the caller's own employee records, one per organization they belong to");
        for (String own : new String[] {"GET /api/v1/user", "GET /api/v1/user/web", "PATCH /api/v1/user/{id}",
                "PATCH /api/v1/user/web/{id}"}) {
            EXEMPT.put(own, "the caller's own user record and its own files (profile picture, CV)");
        }
        EXEMPT.put("POST /api/v1/auth/register", "the new user's own record, returned to them as they sign up");
        EXEMPT.put("POST /api/v1/observations/intake/evidence/register",
                "an observation producer registering the files it uploaded, returned to it");

        UNTYPED.put("GET /api/v1/tasks/web/{id}", TaskDto.class);
        UNTYPED.put("GET /api/v1/tasks/{id}", TaskDto.class);
        UNTYPED.put("GET /api/v1/project/web/{id}", ProjectDto.class);
        UNTYPED.put("GET /api/v1/project/{id}", ProjectDto.class);
        UNTYPED.put("GET /api/v1/category/web/{id}", CategoryDto.class);
        UNTYPED.put("GET /api/v1/work-categories/{id}", CategoryDto.class);
    }

    @ArchTest
    static void everyClientCallableHandlerThatCarriesPeopleOrIssuesReachesTheView(JavaClasses classes) {
        Set<String> clientKeys = clientOwnerKeys();
        Set<String> missing = new TreeSet<>();
        Set<String> exemptFound = new TreeSet<>();
        for (Handler handler : handlers(classes)) {
            Set<Carried> carried = carried(handler.returnType());
            if (!clientMayCall(handler.guard(), clientKeys) || carried.isEmpty()) {
                continue;
            }
            if (EXEMPT.containsKey(handler.key())) {
                exemptFound.add(handler.key());
                continue;
            }
            for (Carried kind : carried) {
                if (!reaches(handler.javaMethod(), kind)) {
                    missing.add(handler.key() + " " + kind + " (" + handler.javaMethod().getFullName() + ")");
                }
            }
        }
        assertThat(missing)
                .as("handlers a client or owner can call whose response carries an employee record, an issue, a "
                        + "file or a search hit, and that never narrow it for the caller: map people and issues "
                        + "through ReaderView, files through ReaderView or ClientDocuments, hits by the caller's "
                        + "projectsReached; or list the handler as exempt in ReaderViewRatchetTest with the reason")
                .isEmpty();
        Set<String> stale = new TreeSet<>(EXEMPT.keySet());
        stale.removeAll(exemptFound);
        assertThat(stale)
                .as("exempt handlers in ReaderViewRatchetTest that are gone or no longer carry people; remove them")
                .isEmpty();
    }

    @ArchTest
    static void everyClientCallableHandlerWithAnUntypedResponseIsListed(JavaClasses classes) {
        Set<String> clientKeys = clientOwnerKeys();
        Set<String> found = new TreeSet<>();
        for (Handler handler : handlers(classes)) {
            if (clientMayCall(handler.guard(), clientKeys) && handler.untyped()) {
                found.add(handler.key());
            }
        }
        Set<String> unlisted = new TreeSet<>(found);
        unlisted.removeAll(UNTYPED.keySet());
        Set<String> stale = new TreeSet<>(UNTYPED.keySet());
        stale.removeAll(found);
        assertThat(unlisted)
                .as("handlers a client or owner can call whose declared response type does not say what it "
                        + "carries: declare the type, or list the handler in ReaderViewRatchetTest.UNTYPED with "
                        + "what it returns")
                .isEmpty();
        assertThat(stale).as("UNTYPED handlers in ReaderViewRatchetTest that are gone; remove them").isEmpty();
    }

    /** The checks must tell the cases apart, or a pass proves nothing. */
    @ArchTest
    static void theChecksTellTheCasesApart(JavaClasses classes) {
        Set<String> clientKeys = clientOwnerKeys();
        Map<String, Handler> byKey = new HashMap<>();
        handlers(classes).forEach(handler -> byKey.put(handler.key(), handler));

        Handler readATask = byKey.get("GET /api/v1/tasks/web/{id}");
        assertThat(clientMayCall(readATask.guard(), clientKeys)).isTrue();
        assertThat(carries(readATask.returnType())).isTrue();
        assertThat(reachesView(readATask.javaMethod())).isTrue();

        Handler search = byKey.get("GET /api/v1/search/web");
        assertThat(clientMayCall(search.guard(), clientKeys)).isTrue();
        assertThat(carried(search.returnType())).containsExactly(Carried.SEARCH_HITS);
        assertThat(reaches(search.javaMethod(), Carried.SEARCH_HITS)).isTrue();

        Handler evidence = byKey.get("GET /api/v1/inspections/web/{id}/evidence");
        assertThat(carried(evidence.returnType())).containsExactly(Carried.FILES);
        assertThat(reaches(evidence.javaMethod(), Carried.FILES)).isTrue();
        assertThat(reaches(byKey.get("GET /api/v1/user/web").javaMethod(), Carried.FILES)).isFalse();

        Handler readAProject = byKey.get("GET /api/v1/project/{id}");
        assertThat(readAProject.untyped()).isTrue();
        assertThat(carries(readAProject.returnType())).isTrue();
        assertThat(carries(ResolvableType.forClass(CategoryDto.class))).isFalse();

        Handler ownRecords = byKey.get("GET /api/v1/user/web/employees");
        assertThat(carries(ownRecords.returnType())).isTrue();
        assertThat(reachesView(ownRecords.javaMethod())).isFalse();

        assertThat(clientKeys).contains("projects:read", "tasks:read").doesNotContain("team:read", "issues:read");
        assertThat(clientMayCall("@access.can('team', 'read')", clientKeys)).isFalse();
        assertThat(clientMayCall("@access.can('team', 'read') or @access.can('tasks', 'read')", clientKeys)).isTrue();
        assertThat(clientMayCall("@access.can('tasks', 'read') and @access.can('team', 'read')", clientKeys)).isFalse();
        assertThat(clientMayCall("@access.canOn(#projectId, 'wbs', 'read')", clientKeys)).isTrue();
        assertThat(clientMayCall("denyAll()", clientKeys)).isFalse();
        assertThat(clientMayCall("isAuthenticated()", clientKeys)).isTrue();
        assertThat(clientMayCall(null, clientKeys)).isTrue();
    }

    // ---------------------------------------------------------------------------------------

    record Handler(String key, JavaMethod javaMethod, String guard, ResolvableType returnType, boolean untyped) {
    }

    private static List<Handler> handlers(JavaClasses classes) {
        Map<String, Handler> handlers = new LinkedHashMap<>();
        for (JavaClass javaClass : classes) {
            if (!javaClass.isMetaAnnotatedWith(Controller.class)) {
                continue;
            }
            Class<?> controller = javaClass.reflect();
            RequestMapping base = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
            PreAuthorize classGuard = AnnotatedElementUtils.findMergedAnnotation(controller, PreAuthorize.class);
            for (Method method : ReflectionUtils.getUniqueDeclaredMethods(controller)) {
                RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (mapping == null || Modifier.isStatic(method.getModifiers())) {
                    continue;
                }
                PreAuthorize guard = AnnotatedElementUtils.findMergedAnnotation(method, PreAuthorize.class);
                String expression = guard != null ? guard.value() : classGuard != null ? classGuard.value() : null;
                JavaMethod javaMethod = classes.get(method.getDeclaringClass())
                        .getMethod(method.getName(), method.getParameterTypes());
                ResolvableType returnType = ResolvableType.forMethodReturnType(method, controller);
                RequestMethod[] verbs = mapping.method().length == 0 ? new RequestMethod[] {RequestMethod.GET}
                        : mapping.method();
                for (RequestMethod verb : verbs) {
                    for (String path : pathsOf(base, mapping)) {
                        String key = verb.name() + " " + path;
                        ResolvableType declared = UNTYPED.containsKey(key) && untyped(returnType)
                                ? ResolvableType.forClass(UNTYPED.get(key)) : returnType;
                        handlers.put(key, new Handler(key, javaMethod, expression, declared, untyped(returnType)));
                    }
                }
            }
        }
        return List.copyOf(handlers.values());
    }

    /** The permission keys the client-or-owner starting role is seeded with, at any scope. */
    static Set<String> clientOwnerKeys() {
        Set<String> keys = new TreeSet<>();
        try {
            Resource[] files = new PathMatchingResourcePatternResolver()
                    .getResources("classpath*:db/data/access/role-template-grants*.csv");
            assertThat(files).isNotEmpty();
            for (Resource file : files) {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(file.getInputStream(), StandardCharsets.UTF_8))) {
                    reader.lines()
                            .map(line -> line.split(","))
                            .filter(columns -> columns.length >= 4 && columns[1].trim().equals(CLIENT_OWNER))
                            .forEach(columns -> keys.add(columns[2].trim()));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return keys;
    }

    /** Whether a caller holding only these keys could pass the guard. Errs towards yes. */
    static boolean clientMayCall(String guard, Set<String> clientKeys) {
        if (guard == null || guard.isBlank()) {
            return true;
        }
        SpelExpression expression = (SpelExpression) new SpelExpressionParser().parseRaw(guard);
        return passes(expression.getAST(), clientKeys);
    }

    private static boolean passes(SpelNode node, Set<String> clientKeys) {
        if (node instanceof OpAnd) {
            return passes(node.getChild(0), clientKeys) && passes(node.getChild(1), clientKeys);
        }
        if (node instanceof OpOr) {
            return passes(node.getChild(0), clientKeys) || passes(node.getChild(1), clientKeys);
        }
        if (node instanceof CompoundExpression && node.getChildCount() == 2
                && node.getChild(0) instanceof BeanReference bean
                && node.getChild(1) instanceof MethodReference method) {
            if (!bean.toStringAST().equals("@access")) {
                return true;
            }
            return switch (method.getName()) {
                case "can", "canOn", "canOnAnyProject", "canIn" -> clientKeys.contains(keyOf(method));
                default -> true;
            };
        }
        if (node instanceof MethodReference method) {
            return switch (method.getName()) {
                case "denyAll" -> false;
                // Platform roles: a client or owner is an organization member and holds none.
                case "hasRole", "hasAnyRole", "hasAuthority", "hasAnyAuthority" -> false;
                default -> true;
            };
        }
        return true;
    }

    /** The area and action of an {@code @access} check: its last two string arguments. */
    private static String keyOf(MethodReference method) {
        List<String> literals = new ArrayList<>();
        for (int i = 0; i < method.getChildCount(); i++) {
            if (method.getChild(i) instanceof StringLiteral literal) {
                literals.add(String.valueOf(literal.getLiteralValue().getValue()));
            }
        }
        assertThat(literals).as(method.toStringAST()).hasSizeGreaterThanOrEqualTo(2);
        return literals.get(literals.size() - 2) + ":" + literals.get(literals.size() - 1);
    }

    /** Whether a response of this type can carry an employee record or an issue. */
    static boolean carries(ResolvableType type) {
        return carried(type).contains(Carried.PEOPLE_OR_ISSUES);
    }

    /**
     * What a response of this type can carry, read through generic arguments, arrays and the fields of
     * the application's own types. A field or argument declared {@code Object}, or a map's
     * {@code Object} values, cannot be read this way: that is the known limit, and the untyped
     * handlers are listed by hand for the same reason.
     */
    static Set<Carried> carried(ResolvableType type) {
        Set<Carried> found = java.util.EnumSet.noneOf(Carried.class);
        collect(type, new HashSet<>(), found);
        return found;
    }

    private static void collect(ResolvableType type, Set<String> seen, Set<Carried> found) {
        Class<?> raw = type.resolve();
        if (raw == null || !seen.add(type.toString())) {
            return;
        }
        for (Carried kind : Carried.values()) {
            if (kind.types.stream().anyMatch(carried -> carried.isAssignableFrom(raw))) {
                found.add(kind);
            }
        }
        if (raw.isArray()) {
            collect(type.getComponentType(), seen, found);
            return;
        }
        for (ResolvableType argument : type.getGenerics()) {
            collect(argument, seen, found);
        }
        if (!raw.getName().startsWith(ROOT) || raw.isEnum()) {
            return;
        }
        for (Class<?> owner = raw; owner != null && owner.getName().startsWith(ROOT); owner = owner.getSuperclass()) {
            for (Field field : owner.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers())) {
                    collect(ResolvableType.forField(field, type), seen, found);
                }
            }
        }
    }

    /** Whether the declared response type leaves its body unsaid. */
    static boolean untyped(ResolvableType type) {
        Class<?> raw = type.resolve();
        if (raw == null || raw == Object.class) {
            return true;
        }
        if (raw == Void.TYPE || raw == Void.class) {
            return false;
        }
        if (!raw.getName().startsWith(ROOT)) {
            for (ResolvableType argument : type.getGenerics()) {
                if (argument.resolve() == null || argument.resolve() == Object.class) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean reachesView(JavaMethod start) {
        return reaches(start, Carried.PEOPLE_OR_ISSUES);
    }

    /**
     * Whether the handler's call graph reaches what narrows this kind. Any call within the depth
     * counts, whichever branch it sits on: the service tests pin that the narrowed value is the one
     * returned. That is the known limit of a call-graph check.
     */
    private static boolean reaches(JavaMethod start, Carried kind) {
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
                if (kind.narrows(call)) {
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
