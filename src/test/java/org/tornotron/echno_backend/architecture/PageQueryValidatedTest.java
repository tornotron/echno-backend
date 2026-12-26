package org.tornotron.echno_backend.architecture;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import jakarta.validation.Valid;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Controller;
import org.springframework.util.ReflectionUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import org.tornotron.echno_backend.common.pagination.PageQuery;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every handler that takes a {@link PageQuery} validates it.
 *
 * <p>The bounds on {@code pageNo}, {@code pageSize}, {@code page} and {@code size} live on the
 * fields and run only when the parameter carries {@code @Valid}. Without it a size above the row
 * cap reaches {@code PageRequest.of} unchecked, and a size of zero fails there as a 500 instead of
 * a 400 naming the parameter. Two handlers shipped that way.
 */
@AnalyzeClasses(
        packages = "org.tornotron.echno_backend",
        importOptions = ImportOption.DoNotIncludeTests.class)
class PageQueryValidatedTest {

    @ArchTest
    static void everyPageQueryParameterIsValidated(JavaClasses productionClasses) {
        Set<String> unvalidated = new TreeSet<>();
        int seen = 0;
        for (JavaClass javaClass : productionClasses) {
            if (!javaClass.isMetaAnnotatedWith(Controller.class)) {
                continue;
            }
            Class<?> controller = javaClass.reflect();
            for (Method method : ReflectionUtils.getUniqueDeclaredMethods(controller)) {
                if (AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class) == null) {
                    continue;
                }
                for (Parameter parameter : method.getParameters()) {
                    if (!PageQuery.class.isAssignableFrom(parameter.getType())) {
                        continue;
                    }
                    seen++;
                    if (!parameter.isAnnotationPresent(Valid.class)) {
                        unvalidated.add(controller.getSimpleName() + "#" + method.getName());
                    }
                }
            }
        }

        assertThat(seen).as("handlers taking a PageQuery").isPositive();
        assertThat(unvalidated).as("PageQuery parameters without @Valid").isEmpty();
    }
}
