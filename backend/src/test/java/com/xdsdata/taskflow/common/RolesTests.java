package com.xdsdata.taskflow.common;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.xdsdata.taskflow.common.AppProperties.RoleDefinition;
import com.xdsdata.taskflow.support.TestRoles;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Roles are configuration (claude.md §3), so this covers what adding one does, and the mistakes that are
 * worth refusing at startup rather than discovering as a lockout.
 */
class RolesTests {

	private static Map<String, RoleDefinition> shipped() {
		return new LinkedHashMap<>(TestRoles.SHIPPED);
	}

	@Test
	void readsTheConfiguredRolesWithTheirPermissions() {
		Roles roles = TestRoles.catalog();

		assertThat(roles.byName(Roles.IT_MANAGER).can(Permission.MANAGE_ACCOUNTS)).isTrue();
		assertThat(roles.byName(Roles.PROJECT_OWNER).can(Permission.CREATE_PROJECTS)).isTrue();
		assertThat(roles.byName(Roles.PROJECT_OWNER).can(Permission.MANAGE_ACCOUNTS)).isFalse();
		assertThat(roles.byName(Roles.MEMBER).permissions()).isEmpty();
		assertThat(roles.byName(Roles.IT_MANAGER).label()).isEqualTo("IT Manager");
	}

	@Test
	void aRoleAddedToTheConfigurationNeedsNoCode() {
		Map<String, RoleDefinition> configured = shipped();
		configured.put("AUDITOR",
				new RoleDefinition("Auditor", "Reads everything, changes nothing.", 25,
						List.of("VIEW_ALL_WORK", "VIEW_ACTIVITY_LOG")));

		Roles roles = new Roles(configured, Roles.MEMBER);
		Role auditor = roles.byName("AUDITOR");

		assertThat(auditor.label()).isEqualTo("Auditor");
		assertThat(auditor.can(Permission.VIEW_ALL_WORK)).isTrue();
		assertThat(auditor.can(Permission.VIEW_ACTIVITY_LOG)).isTrue();
		assertThat(auditor.can(Permission.MANAGE_ACCOUNTS)).isFalse();
		assertThat(auditor.can(Permission.CREATE_PROJECTS)).isFalse();
		assertThat(roles.namesWith(Permission.VIEW_ALL_WORK)).contains("AUDITOR", Roles.IT_MANAGER);
	}

	@Test
	void listsRolesMostPrivilegedFirst() {
		assertThat(TestRoles.catalog().all().stream().map(Role::name))
			.containsExactly(Roles.IT_MANAGER, Roles.PROJECT_OWNER, Roles.MEMBER);
	}

	/** A token can carry several realm roles; rank settles which one TaskFlow uses. */
	@Test
	void picksTheHighestRankedRoleTheRealmGranted() {
		Roles roles = TestRoles.catalog();

		assertThat(roles.mostPrivileged(List.of(Roles.MEMBER, Roles.IT_MANAGER)).orElseThrow().name())
			.isEqualTo(Roles.IT_MANAGER);
		assertThat(roles.mostPrivileged(List.of("offline_access", Roles.MEMBER)).orElseThrow().name())
			.isEqualTo(Roles.MEMBER);
		assertThat(roles.mostPrivileged(List.of("offline_access", "uma_authorization"))).isEmpty();
	}

	/** Removing a role from the configuration must not break the accounts still holding it. */
	@Test
	void anUnconfiguredRoleKeepsWorkingButPermitsNothing() {
		Role gone = TestRoles.catalog().byName("RETIRED_ROLE");

		assertThat(gone.name()).isEqualTo("RETIRED_ROLE");
		assertThat(gone.permissions()).isEmpty();
		assertThat(gone.label()).isEqualTo("RETIRED_ROLE");
	}

	@Test
	void refusesAnUnknownPermission() {
		Map<String, RoleDefinition> configured = shipped();
		configured.put("TYPO", new RoleDefinition("Typo", "", 5, List.of("MANAGE_EVERYTHING")));

		assertThatThrownBy(() -> new Roles(configured, Roles.MEMBER)).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("MANAGE_EVERYTHING")
			.hasMessageContaining("MANAGE_ACCOUNTS");
	}

	@Test
	void refusesARoleNameThatCannotBeARealmRole() {
		Map<String, RoleDefinition> configured = shipped();
		configured.put("team lead", new RoleDefinition("Team Lead", "", 5, List.of()));

		assertThatThrownBy(() -> new Roles(configured, Roles.MEMBER)).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("team lead");
	}

	/** Without this, a configuration change could leave nobody able to administer accounts. */
	@Test
	void refusesAConfigurationWhereNobodyCanManageAccounts() {
		Map<String, RoleDefinition> configured = Map.of(Roles.MEMBER,
				new RoleDefinition("Member", "", 10, List.of("CREATE_PROJECTS")));

		assertThatThrownBy(() -> new Roles(configured, Roles.MEMBER)).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("MANAGE_ACCOUNTS");
	}

	/** People who register themselves get the default role, so it must not be able to administer accounts. */
	@Test
	void refusesADefaultRoleThatCanManageAccounts() {
		assertThatThrownBy(() -> new Roles(shipped(), Roles.IT_MANAGER)).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("MANAGE_ACCOUNTS");
	}

	@Test
	void refusesADefaultRoleThatIsNotConfigured() {
		assertThatThrownBy(() -> new Roles(shipped(), "NOBODY")).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("NOBODY");
	}

	/** The @PreAuthorize expressions are strings, so nothing but a test can catch a typo in them. */
	@Test
	void everyPreAuthorizeExpressionNamesRealPermissions() {
		List<String> expressions = List.of(Permission.Check.VIEW_ALL_WORK, Permission.Check.VIEW_ACTIVITY_LOG,
				Permission.Check.MANAGE_ACCOUNTS, Permission.Check.CREATE_PROJECTS, Permission.Check.READ_ACCOUNTS);

		for (String expression : expressions) {
			assertThat(expression).startsWith("hasA").endsWith("')");
			for (String quoted : expression.split("'")) {
				if (quoted.startsWith(Permission.AUTHORITY_PREFIX)) {
					assertThat(Permission.of(quoted.substring(Permission.AUTHORITY_PREFIX.length())))
						.as("permission named in %s", expression)
						.isPresent();
				}
			}
		}
	}

}
