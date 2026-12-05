package com.firesafety.auth;

import org.junit.jupiter.api.Test;
import com.firesafety.controller.PublicDisplayController;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class BusinessPermissionCoverageTest {
    @Test
    void everyBusinessRouteDeclaresARegisteredActionAndPreservesLegacyWriteRoleMapping() throws Exception {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        int protectedRoutes = 0;
        int publicDisplayRoutes = 0;
        for (var candidate : scanner.findCandidateComponents("com.firesafety.controller")) {
            Class<?> controller = Class.forName(candidate.getBeanClassName());
            for (var method : controller.getDeclaredMethods()) {
                RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (mapping == null) {
                    continue;
                }
                if (method.isAnnotationPresent(BusinessSelfRead.class)) {
                    assertThat(mapping.method()).containsOnly(RequestMethod.GET);
                    continue;
                }
                if (method.isAnnotationPresent(PublicDisplayRead.class)) {
                    assertThat(controller).isEqualTo(PublicDisplayController.class);
                    assertThat(mapping.method()).containsOnly(RequestMethod.GET);
                    publicDisplayRoutes++;
                    continue;
                }
                var permission = method.getAnnotation(BusinessPermission.class);
                assertThat(permission).as("%s.%s", controller.getSimpleName(), method.getName()).isNotNull();
                var definition = BusinessPermissionCatalog.DEFINITIONS.stream()
                        .filter(item -> item.key().equals(permission.value())).findFirst();
                assertThat(definition).as("registered action for %s", method).isPresent();
                boolean read = Arrays.stream(mapping.method())
                        .allMatch(verb -> verb == RequestMethod.GET || verb == RequestMethod.HEAD);
                if (!read) {
                    var mutation = method.getAnnotation(BusinessWrite.class);
                    assertThat(mutation).as("write boundary for %s", method).isNotNull();
                    assertThat(definition.get().roles()).as("legacy role migration for %s", method)
                            .isEqualTo(Set.of(mutation.value()));
                }
                protectedRoutes++;
            }
        }
        assertThat(protectedRoutes).isGreaterThan(90);
        assertThat(publicDisplayRoutes).isEqualTo(3);
    }
}
