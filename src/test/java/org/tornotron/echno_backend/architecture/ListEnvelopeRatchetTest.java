package org.tornotron.echno_backend.architecture;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import org.springframework.core.ResolvableType;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.data.domain.Slice;
import org.springframework.http.HttpEntity;
import org.springframework.stereotype.Controller;
import org.springframework.util.ReflectionUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.tornotron.echno_backend.common.pagination.PageResponse;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A list endpoint answers with {@link PageResponse}, and the ones that do not yet can only get
 * fewer.
 *
 * <p>Every {@code GET} handler whose body is a Spring Data {@code Page} or {@code Slice}, or a bare
 * JSON array (a collection or an array type), is listed in
 * {@code src/test/resources/pagination/unenveloped-list-endpoints.txt}, one {@code GET path} per
 * line. The listed set and the set found in code must be equal, so the test fails in both
 * directions:
 * <ul>
 *   <li>a new endpoint that returns a bare array or a Spring page fails, because it is not listed:
 *       return {@code PageResponse} instead;</li>
 *   <li>an endpoint moved onto {@code PageResponse} fails until its line is deleted, so the file
 *       never claims more debt than there is and the count only goes down.</li>
 * </ul>
 *
 * <p>Handlers are read the way {@link OpenApiPageSizeDefaultTest} reads them: inherited handlers
 * too, since a mobile controller that extends its web twin serves the twin's handlers on its own
 * path, and each path a handler answers on counts once.
 */
@AnalyzeClasses(
        packages = "org.tornotron.echno_backend",
        importOptions = ImportOption.DoNotIncludeTests.class)
class ListEnvelopeRatchetTest {

    private static final String ALLOWLIST = "/pagination/unenveloped-list-endpoints.txt";

    /** Where the set found in code is written, so a deliberate change can be copied over. */
    private static final Path ACTUAL = Path.of("build", "unenveloped-list-endpoints.actual.txt");

    @ArchTest
    static void onlyTheListedEndpointsAnswerWithoutTheEnvelope(JavaClasses productionClasses) {
        Set<String> found = unenvelopedListEndpoints(productionClasses);
        writeActual(found);
        Set<String> listed = readAllowlist();

        Set<String> added = new TreeSet<>(found);
        added.removeAll(listed);
        Set<String> gone = new TreeSet<>(listed);
        gone.removeAll(found);

        assertThat(added)
                .as("these GET endpoints return a bare array or a Spring Page; return "
                        + "PageResponse instead (common.pagination.PageResponse.of)")
                .isEmpty();
        assertThat(gone)
                .as("these endpoints no longer return a bare array or a Spring Page; delete their "
                        + "lines from src/test/resources" + ALLOWLIST)
                .isEmpty();
    }

    /**
     * The scan has to tell the two apart, or an equal pair of sets proves nothing: a bare-array
     * listing is found, and a listing already on the envelope is not.
     */
    @ArchTest
    static void theScanTellsAnArrayFromTheEnvelope(JavaClasses productionClasses) {
        Set<String> found = unenvelopedListEndpoints(productionClasses);
        assertThat(found)
                .contains("GET /api/v1/assets/web")
                .doesNotContain("GET /api/v1/assets/web/paginated");
    }

    private static Set<String> unenvelopedListEndpoints(JavaClasses productionClasses) {
        Set<String> endpoints = new TreeSet<>();
        productionClasses.stream()
                .filter(javaClass -> javaClass.isMetaAnnotatedWith(Controller.class))
                .map(JavaClass::reflect)
                .forEach(controller -> {
                    for (Method method : ReflectionUtils.getUniqueDeclaredMethods(controller)) {
                        RequestMapping mapping = AnnotatedElementUtils
                                .findMergedAnnotation(method, RequestMapping.class);
                        if (mapping == null || !answersGet(mapping)) {
                            continue;
                        }
                        if (!isUnenvelopedList(method, controller)) {
                            continue;
                        }
                        for (String path : pathsOf(controller, mapping)) {
                            endpoints.add("GET " + path);
                        }
                    }
                });
        return endpoints;
    }

    private static boolean answersGet(RequestMapping mapping) {
        return mapping.method().length == 0 || List.of(mapping.method()).contains(RequestMethod.GET);
    }

    /** Whether the body a handler answers with is a Spring page or a bare JSON array. */
    private static boolean isUnenvelopedList(Method method, Class<?> controller) {
        ResolvableType body = ResolvableType.forMethodReturnType(method, controller);
        while (HttpEntity.class.isAssignableFrom(body.toClass())
                || Optional.class.equals(body.toClass())) {
            body = body.getGeneric(0);
        }
        Class<?> type = body.toClass();
        if (Slice.class.isAssignableFrom(type)) {
            return true;
        }
        if (Collection.class.isAssignableFrom(type)) {
            return true;
        }
        return type.isArray() && !byte[].class.equals(type);
    }

    private static Set<String> pathsOf(Class<?> controller, RequestMapping mapping) {
        Set<String> paths = new LinkedHashSet<>();
        for (String base : declaredPaths(
                AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class))) {
            for (String tail : declaredPaths(mapping)) {
                paths.add(normalise(base + "/" + tail));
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

    private static Set<String> readAllowlist() {
        try (InputStream in = ListEnvelopeRatchetTest.class.getResourceAsStream(ALLOWLIST)) {
            assertThat(in).as("allowlist " + ALLOWLIST).isNotNull();
            Set<String> listed = new TreeSet<>();
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                String entry = line.strip();
                if (!entry.isEmpty() && !entry.startsWith("#")) {
                    listed.add(entry);
                }
            }
            return listed;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void writeActual(Set<String> found) {
        try {
            Files.createDirectories(ACTUAL.getParent());
            Files.write(ACTUAL, found, StandardCharsets.UTF_8);
        } catch (IOException e) {
            // Only a convenience for whoever updates the allowlist; the assertion is what counts.
        }
    }
}
