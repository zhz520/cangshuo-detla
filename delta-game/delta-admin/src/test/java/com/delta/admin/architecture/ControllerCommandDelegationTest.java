package com.delta.admin.architecture;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

/** Moving an annotation is not enough: each command must cross a public Spring service boundary. */
@AnalyzeClasses(packages = "com.delta", importOptions = ImportOption.DoNotIncludeTests.class)
class ControllerCommandDelegationTest {
    @ArchTest
    static final ArchRule noControllerJdbc = noClasses().that().haveSimpleNameEndingWith("Controller")
            .should().dependOnClassesThat().areAssignableTo(JdbcTemplate.class);

    @ArchTest
    static void writeEndpointsDelegateToRollbackCapableServices(JavaClasses classes) {
        var commands = Map.ofEntries(
                Map.entry("com.delta.admin.controller.AdminOrderController", List.of("assignCs")),
                Map.entry("com.delta.admin.controller.AdminPlayerController", List.of("setDepositAmount", "updatePlayer")),
                Map.entry("com.delta.admin.controller.AdminPlayerLevelController", List.of("create", "update")),
                Map.entry("com.delta.admin.controller.AdminUserController", List.of("adjustBalance")),
                Map.entry("com.delta.cs.controller.CsComplaintController", List.of("create", "process", "resolve")),
                Map.entry("com.delta.cs.controller.CsRelayController", List.of("approve", "reject")),
                Map.entry("com.delta.cs.controller.CsReplaceController", List.of("approve", "reject")),
                Map.entry("com.delta.identity.controller.IdentityVerificationController", List.of("upload", "submit", "autoVerify", "review")),
                Map.entry("com.delta.marketing.controller.RewardGrabSettingsController", List.of("save")),
                Map.entry("com.delta.order.controller.OrderController", List.of("requestReplace")),
                Map.entry("com.delta.order.controller.ReviewController", List.of("add")),
                Map.entry("com.delta.platform.ThemeController", List.of("preferences")),
                Map.entry("com.delta.player.controller.PlayerAccountController", List.of("add")),
                Map.entry("com.delta.player.controller.PlayerController", List.of("apply", "toggleOnlineStatus")),
                Map.entry("com.delta.player.controller.PlayerOrderController", List.of("replaceSelf", "replaceAll")),
                Map.entry("com.delta.user.controller.UserAuthController", List.of("passwordLogin", "resetPassword")),
                Map.entry("com.delta.user.controller.UserController", List.of("bindPhone")));
        commands.forEach((controller, methods) -> methods.forEach(name -> {
            var matches = classes.get(controller).getMethods().stream().filter(m -> m.getName().equals(name)).toList();
            assertThat(matches).as("%s.%s", controller, name).hasSize(1);
            JavaMethod endpoint = matches.get(0);
            assertThat(endpoint.isAnnotatedWith(Transactional.class)).as(endpoint.getFullName()).isFalse();
            var boundaries = endpoint.getMethodCallsFromSelf().stream()
                    .flatMap(call -> call.getTarget().resolveMember().stream())
                    .filter(target -> target.getOwner().isAnnotatedWith(Service.class))
                    .filter(target -> target.isAnnotatedWith(Transactional.class))
                    .map(JavaMethod::reflect).toList();
            assertThat(boundaries).as("transactional service called by %s", endpoint.getFullName()).singleElement()
                    .satisfies(method -> {
                        assertThat(Modifier.isPublic(method.getModifiers())).isTrue();
                        assertThat(Arrays.asList(method.getAnnotation(Transactional.class).rollbackFor())).contains(Exception.class);
                    });
        }));
    }
}
