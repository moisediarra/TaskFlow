package com.xdsdata.taskflow.common;

import java.util.LinkedHashMap;
import java.util.Map;

import com.xdsdata.taskflow.common.AppProperties.RoleDefinition;
import org.junit.jupiter.api.Test;

import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Adding a role in Docker means environment variables rather than a file, and the translation from
 * {@code APP_ROLES_...} to {@code app.roles...} has a trap in it: a plain underscore separates property
 * names, so a role whose own name contains one has to be bracketed. This pins down what the README tells
 * people to type.
 */
class RoleEnvironmentBindingTests {

	private static Map<String, RoleDefinition> bind(Map<String, Object> environment) {
		MutablePropertySources sources = new MutablePropertySources();
		sources.addFirst(new SystemEnvironmentPropertySource("systemEnvironment", environment));
		return new Binder(ConfigurationPropertySources.from(sources))
			.bind("app.roles", Bindable.mapOf(String.class, RoleDefinition.class))
			.orElseGet(Map::of);
	}

	@Test
	void aSingleWordRoleBindsFromEnvironmentVariables() {
		Map<String, Object> environment = new LinkedHashMap<>();
		environment.put("APP_ROLES_AUDITOR_LABEL", "Auditor");
		environment.put("APP_ROLES_AUDITOR_DESCRIPTION", "Reads everything, changes nothing.");
		environment.put("APP_ROLES_AUDITOR_RANK", "25");
		environment.put("APP_ROLES_AUDITOR_PERMISSIONS_0", "VIEW_ALL_WORK");
		environment.put("APP_ROLES_AUDITOR_PERMISSIONS_1", "VIEW_ACTIVITY_LOG");

		Map<String, RoleDefinition> bound = bind(environment);

		assertThat(bound).containsOnlyKeys("auditor");
		RoleDefinition auditor = bound.get("auditor");
		assertThat(auditor.label()).isEqualTo("Auditor");
		assertThat(auditor.rank()).isEqualTo(25);
		assertThat(auditor.permissions()).containsExactly("VIEW_ALL_WORK", "VIEW_ACTIVITY_LOG");

		// Roles upper-cases the key, so the lower-case name an environment variable yields still matches
		// the Keycloak realm role.
		Roles roles = new Roles(withShipped(bound), Roles.MEMBER);
		assertThat(roles.byName("AUDITOR").can(Permission.VIEW_ALL_WORK)).isTrue();
	}

	/** Without brackets the underscore reads as a separator and the role is lost, so the README uses them. */
	@Test
	void aRoleNameContainingAnUnderscoreNeedsBrackets() {
		Map<String, Object> unbracketed = new LinkedHashMap<>();
		unbracketed.put("APP_ROLES_TEAM_LEAD_LABEL", "Team Lead");
		unbracketed.put("APP_ROLES_TEAM_LEAD_PERMISSIONS_0", "CREATE_PROJECTS");

		// "TEAM_LEAD_LABEL" reads as team.lead.label, so no role of that name is bound at all.
		assertThat(bind(unbracketed)).doesNotContainKeys("team_lead", "TEAM_LEAD");

		Map<String, Object> bracketed = new LinkedHashMap<>();
		bracketed.put("APP_ROLES_[TEAM_LEAD]_LABEL", "Team Lead");
		bracketed.put("APP_ROLES_[TEAM_LEAD]_PERMISSIONS_0", "CREATE_PROJECTS");

		Map<String, RoleDefinition> bound = bind(bracketed);

		// The brackets keep the underscore inside the key. The case is lost either way, which is why the
		// catalog upper-cases whatever it is given.
		assertThat(bound).containsOnlyKeys("team_lead");
		assertThat(bound.get("team_lead").label()).isEqualTo("Team Lead");
		assertThat(bound.get("team_lead").permissions()).containsExactly("CREATE_PROJECTS");

		Roles roles = new Roles(withShipped(bound), Roles.MEMBER);
		assertThat(roles.byName("TEAM_LEAD").label()).isEqualTo("Team Lead");
		assertThat(roles.byName("TEAM_LEAD").can(Permission.CREATE_PROJECTS)).isTrue();
	}

	private static Map<String, RoleDefinition> withShipped(Map<String, RoleDefinition> extra) {
		Map<String, RoleDefinition> all = new LinkedHashMap<>(com.xdsdata.taskflow.support.TestRoles.SHIPPED);
		all.putAll(extra);
		return all;
	}

}
