package org.tornotron.echno_backend.architecture;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;
import org.tornotron.echno_backend.common.openapi.LegacyPathAliasCustomizer;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every mapped API path is made of lowercase words joined by hyphens (#916), as in
 * {@code /api/v1/leave-requests/employee-id/{employeeId}}. Path variables are names, not part of
 * the address, so {@code {employeeId}} keeps its camelCase.
 *
 * <p>Reads the mappings from the controllers themselves, so a controller left out of the OpenAPI
 * document is checked too. {@link #DEPRECATED_ALIASES} lists the old camelCase paths still mapped
 * beside their replacements for clients that have not moved yet; it may only shrink. Remove an
 * entry together with its mapping once no client calls it.
 */
@AnalyzeClasses(
        packages = "org.tornotron.echno_backend",
        importOptions = ImportOption.DoNotIncludeTests.class)
class ApiPathFormatTest {

    private static final Pattern WORDS = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*");

    /**
     * Old paths kept for released clients, each beside its hyphenated replacement on the same
     * handler. The mobile attachment paths are here because the mobile controller inherits the
     * web handlers (#998); they go with the web ones.
     */
    static final Set<String> DEPRECATED_ALIASES = Set.of(
            "/api/v1/attachment/web/entityId/{entityId}/entityType/{entityType}",
            "/api/v1/attachment/web/presign/entityId/{entityId}/entityType/{entityType}",
            "/api/v1/attachment/web/register/entityId/{entityId}/entityType/{entityType}",
            "/api/v1/attachment/web/attachmentId/{attachmentId}",
            "/api/v1/attachment/web/attachmentId/{attachmentId}/sharing",
            "/api/v1/attachment/entityId/{entityId}/entityType/{entityType}",
            "/api/v1/attachment/presign/entityId/{entityId}/entityType/{entityType}",
            "/api/v1/attachment/register/entityId/{entityId}/entityType/{entityType}",
            "/api/v1/attachment/attachmentId/{attachmentId}",
            "/api/v1/attachment/attachmentId/{attachmentId}/sharing",
            "/api/v1/employee/web/employeeId/{employeeId}/managerId/{managerId}",
            "/api/v1/employee/web/employeeId/{employeeId}/manager",
            "/api/v1/employee/web/managerId/{managerId}/subordinates",
            "/api/v1/issues/comments/web/issueId/{issueId}",
            "/api/v1/issues/web/taskId/{taskId}",
            "/api/v1/leave-requests/web/employeeId/{employeeId}/submit",
            "/api/v1/leave-requests/web/employeeId/{employeeId}/withdraw",
            "/api/v1/tasks/web/projectId/{projectId}");

    @ArchTest
    static void everyMappedPathUsesHyphenatedWords(JavaClasses classes) {
        Set<String> mapped = mappedPaths(classes);

        Set<String> offending = new TreeSet<>();
        for (String path : mapped) {
            if (!isHyphenated(path) && !DEPRECATED_ALIASES.contains(path)) {
                offending.add(path);
            }
        }
        assertThat(offending)
                .as("API paths use lowercase words joined by hyphens, for example employee-id, not employeeId (#916)")
                .isEmpty();
    }

    @ArchTest
    static void everyDeprecatedAliasIsStillMappedBesideItsReplacement(JavaClasses classes) {
        Set<String> mapped = mappedPaths(classes);

        for (String alias : DEPRECATED_ALIASES) {
            assertThat(mapped).as("a listed alias that is no longer mapped is removed from the list").contains(alias);
            assertThat(mapped).as("the replacement of %s", alias)
                    .contains(LegacyPathAliasCustomizer.hyphenated(alias));
        }
    }

    static boolean isHyphenated(String path) {
        return Arrays.stream(path.split("/"))
                .filter(segment -> !segment.isEmpty())
                .allMatch(segment -> (segment.startsWith("{") && segment.endsWith("}"))
                        || segment.equals("*") || segment.equals("**")
                        || WORDS.matcher(segment).matches());
    }

    private static Set<String> mappedPaths(JavaClasses classes) {
        Set<String> paths = new TreeSet<>();
        for (JavaClass javaClass : classes) {
            if (!javaClass.isMetaAnnotatedWith(Controller.class) || javaClass.getModifiers().contains(JavaModifier.ABSTRACT)) {
                continue;
            }
            Class<?> controller = javaClass.reflect();
            RequestMapping onClass = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
            String[] prefixes = onClass == null || onClass.path().length == 0 ? new String[] {""} : onClass.path();
            for (Method method : controller.getMethods()) {
                RequestMapping onMethod = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (onMethod == null) {
                    continue;
                }
                String[] suffixes = onMethod.path().length == 0 ? new String[] {""} : onMethod.path();
                for (String prefix : prefixes) {
                    for (String suffix : suffixes) {
                        paths.add(join(prefix, suffix));
                    }
                }
            }
        }
        return paths;
    }

    private static String join(String prefix, String suffix) {
        String joined = ("/" + prefix + "/" + suffix).replaceAll("/+", "/");
        return joined.length() > 1 && joined.endsWith("/") ? joined.substring(0, joined.length() - 1) : joined;
    }
}
