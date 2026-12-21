package com.xdsdata.taskflow.auth;

import com.xdsdata.taskflow.common.Roles;
import com.xdsdata.taskflow.support.IntegrationTest;
import org.junit.jupiter.api.Test;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Roles are configuration, not code (claude.md §3). AUDITOR exists only in application-test.yml and in the
 * realm role this test creates: nothing in the application mentions it, so whatever it can reach here, it
 * reaches because of its permissions alone.
 */
class ConfiguredRoleIntegrationTests extends IntegrationTest {

	private static final String AUDITOR = "AUDITOR";

	@Test
	void aRoleThatOnlyConfigurationKnowsAboutReachesWhatItsPermissionsAllow() throws Exception {
		keycloak.createRealmRole(AUDITOR, "Reads everything, changes nothing.");
		Session auditor = createUser("Avery Auditor", AUDITOR);

		// VIEW_ALL_WORK and VIEW_ACTIVITY_LOG.
		mvc.perform(getAs(auditor, "/api/management/overview")).andExpect(status().isOk());
		mvc.perform(getAs(auditor, "/api/management/team-activity")).andExpect(status().isOk());
		mvc.perform(getAs(auditor, "/api/management/workload")).andExpect(status().isOk());
		mvc.perform(getAs(auditor, "/api/management/activity-logs")).andExpect(status().isOk());
		mvc.perform(getAs(auditor, "/api/management/projects")).andExpect(status().isOk());
		mvc.perform(getAs(auditor, "/api/management/users")).andExpect(status().isOk());

		// Not MANAGE_ACCOUNTS: reading accounts is allowed, changing them is not.
		mvc.perform(postAs(auditor, "/api/management/users",
				body("name", "New Person", "email", uniqueEmail("New Person"), "password", "Long-enough-1",
						"confirmPassword", "Long-enough-1", "role", Roles.MEMBER, "currentPassword", PASSWORD)))
			.andExpect(status().isForbidden());

		// Not CREATE_PROJECTS.
		mvc.perform(postAs(auditor, "/api/projects", body("name", "Audit trail", "description", null)))
			.andExpect(status().isForbidden());
	}

	@Test
	void theProfileCarriesTheConfiguredLabelAndPermissions() throws Exception {
		keycloak.createRealmRole(AUDITOR, "Reads everything, changes nothing.");
		Session auditor = createUser("Pat Profile", AUDITOR);

		mvc.perform(getAs(auditor, "/api/auth/me"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.role").value(AUDITOR))
			.andExpect(jsonPath("$.roleLabel").value("Auditor"))
			.andExpect(jsonPath("$.permissions", containsInAnyOrder("VIEW_ALL_WORK", "VIEW_ACTIVITY_LOG")));
	}

	/** The catalog is what the app builds its role picker from, so it has to list the added role too. */
	@Test
	void theRoleCatalogListsEveryConfiguredRoleMostPrivilegedFirst() throws Exception {
		Session member = register("Cat Reader");

		mvc.perform(getAs(member, "/api/auth/roles"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[*].name").value(hasItem(AUDITOR)))
			.andExpect(jsonPath("$[0].name").value(Roles.IT_MANAGER))
			.andExpect(jsonPath("$[1].name").value(AUDITOR))
			.andExpect(jsonPath("$[*].name").value(hasItem(Roles.MEMBER)));
	}

	/** A realm role TaskFlow has no entry for is not a TaskFlow role; the account falls back to the default. */
	@Test
	void aRealmRoleThatIsNotConfiguredIsIgnored() throws Exception {
		keycloak.createRealmRole("WAREHOUSE_STAFF", "Belongs to another application in this realm.");
		String email = uniqueEmail("Wanda Warehouse");
		String keycloakId = keycloak.createSelfRegisteredAccount("Wanda Warehouse", email, PASSWORD);
		keycloak.grantRealmRole(keycloakId, "WAREHOUSE_STAFF");
		Session outsider = login(email, PASSWORD);

		mvc.perform(getAs(outsider, "/api/auth/me"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.role").value(Roles.PROJECT_OWNER))
			.andExpect(jsonPath("$.permissions", not(hasItem("MANAGE_ACCOUNTS"))));
	}

}
