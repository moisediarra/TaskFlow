package com.xdsdata.taskflow.auth;

import com.xdsdata.taskflow.common.Roles;
import com.xdsdata.taskflow.support.IntegrationTest;
import com.xdsdata.taskflow.users.User;
import org.junit.jupiter.api.Test;

import org.springframework.http.HttpHeaders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Sign-in through Keycloak: how a realm account becomes a TaskFlow profile, where its role comes from, and
 * what stops working the moment an IT Manager takes a session away.
 */
class AuthIntegrationTests extends IntegrationTest {

	@Test
	void theSignInSettingsAreServedWithoutAToken() throws Exception {
		mvc.perform(get("/api/auth/config"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.realm").value("taskflow"))
			.andExpect(jsonPath("$.clientId").value("taskflow-web"))
			.andExpect(jsonPath("$.authServerUrl").isNotEmpty())
			.andExpect(jsonPath("$.accountUrl").isNotEmpty());
	}

	@Test
	void signingUpThroughKeycloakCreatesAProfileWithTheDefaultRole() throws Exception {
		Session user = register("Jane Newcomer");

		mvc.perform(getAs(user, "/api/auth/me"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.email").value(user.email()))
			.andExpect(jsonPath("$.name").value("Jane Newcomer"))
			// Keycloak grants no TaskFlow role on registration, so app.default-role applies.
			.andExpect(jsonPath("$.role").value("PROJECT_OWNER"))
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.passwordHash").doesNotExist());

		User profile = users.getById(user.userId());
		assertThat(profile.getKeycloakId()).isNotBlank();
	}

	@Test
	void theRealmRoleDecidesWhatTheAccountCanReach() throws Exception {
		Session itManager = createUser("Ida Manager", Roles.IT_MANAGER);
		Session member = createUser("Mark Member", Roles.MEMBER);

		mvc.perform(getAs(itManager, "/api/auth/me")).andExpect(jsonPath("$.role").value("IT_MANAGER"));
		mvc.perform(getAs(itManager, "/api/management/overview")).andExpect(status().isOk());

		mvc.perform(getAs(member, "/api/auth/me")).andExpect(jsonPath("$.role").value("MEMBER"));
		mvc.perform(getAs(member, "/api/management/overview")).andExpect(status().isForbidden());
	}

	/** A profile that predates Keycloak is claimed by the realm account with its address, not duplicated. */
	@Test
	void anExistingProfileIsClaimedByItsKeycloakAccount() throws Exception {
		String email = uniqueEmail("Olivia Older");
		User existing = users.create(null, "Olivia Older", email, Roles.MEMBER, "Analyst");
		keycloak.createSelfRegisteredAccount("Olivia Older", email, PASSWORD);

		Session session = login(email, PASSWORD);

		assertThat(session.userId()).isEqualTo(existing.getId());
		User claimed = users.getById(existing.getId());
		assertThat(claimed.getKeycloakId()).isNotBlank();
		assertThat(claimed.getJobTitle()).isEqualTo("Analyst");
		// Keycloak decides the role, and it grants none here, so the default takes over from MEMBER.
		assertThat(claimed.getRole()).isEqualTo(Roles.PROJECT_OWNER);
	}

	@Test
	void tokensThatAreNotOursAreRefused() throws Exception {
		mvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer not-a-real-token"))
			.andExpect(status().isUnauthorized());
		mvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer "
				+ "eyJhbGciOiJub25lIn0.eyJzdWIiOiJhbnlvbmUifQ."))
			.andExpect(status().isUnauthorized());
	}

	@Test
	void deactivatedAccountsAreBlockedImmediately() throws Exception {
		Session itManager = createUser("Admin Deactivator", Roles.IT_MANAGER);
		Session member = register("Leaving Member");
		mvc.perform(getAs(member, "/api/auth/me")).andExpect(status().isOk());

		mvc.perform(patchAs(itManager, "/api/management/users/{id}/status",
				body("status", "DEACTIVATED", "currentPassword", PASSWORD), member.userId()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("DEACTIVATED"));

		// The token they already hold stops working, and Keycloak will not issue another.
		mvc.perform(getAs(member, "/api/auth/me")).andExpect(status().isUnauthorized());
		assertThat(keycloak.canSignIn(member.email(), PASSWORD)).isFalse();

		// Reactivation doesn't revive the session from before: the person signs in again.
		mvc.perform(patchAs(itManager, "/api/management/users/{id}/status",
				body("status", "ACTIVE", "currentPassword", PASSWORD), member.userId()))
			.andExpect(status().isOk());
		mvc.perform(getAs(member, "/api/auth/me")).andExpect(status().isUnauthorized());
		login(member.email(), PASSWORD);
	}

	/** The role travels in the token, so changing it has to end the sessions carrying the old one. */
	@Test
	void changingSomeonesRoleEndsTheirSessions() throws Exception {
		Session itManager = createUser("Admin Promoter", Roles.IT_MANAGER);
		Session member = createUser("Rising Member", Roles.MEMBER);

		mvc.perform(patchAs(itManager, "/api/management/users/{id}/role",
				body("role", "PROJECT_OWNER", "currentPassword", PASSWORD), member.userId()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.role").value("PROJECT_OWNER"));

		mvc.perform(getAs(member, "/api/auth/me")).andExpect(status().isUnauthorized());
		Session again = login(member.email(), PASSWORD);
		mvc.perform(getAs(again, "/api/auth/me")).andExpect(jsonPath("$.role").value("PROJECT_OWNER"));
	}

	@Test
	void requestsWithoutTokenGetAProblemDocument() throws Exception {
		mvc.perform(get("/api/projects"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
			.andExpect(jsonPath("$.requestId").isNotEmpty());
	}

}
