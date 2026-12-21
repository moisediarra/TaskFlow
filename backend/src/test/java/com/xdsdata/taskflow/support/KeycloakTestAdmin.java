package com.xdsdata.taskflow.support;

import java.net.URI;
import java.util.List;
import java.util.Map;

import com.xdsdata.taskflow.common.AppProperties;

import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Talks to the Keycloak container the way the outside world does, for the two things the application
 * itself never does: creating the kind of account someone gets by signing up on Keycloak's own
 * registration page (no TaskFlow role at all), and signing in to obtain an access token.
 */
public class KeycloakTestAdmin {

	private final RestClient http = RestClient.create();

	private final AppProperties.Keycloak keycloak;

	public KeycloakTestAdmin(AppProperties.Keycloak keycloak) {
		this.keycloak = keycloak;
	}

	/**
	 * An account with a usable password and no realm role, as self-registration produces. Keycloak wants a
	 * first and a last name, so a single-word name becomes both.
	 */
	public String createSelfRegisteredAccount(String name, String email, String password) {
		int space = name.indexOf(' ');
		URI location = http.post()
			.uri(keycloak.adminRealmUrl() + "/users")
			.header("Authorization", "Bearer " + serviceAccountToken())
			.contentType(MediaType.APPLICATION_JSON)
			.body(Map.of("username", email, "email", email, "firstName",
					space < 0 ? name : name.substring(0, space), "lastName",
					space < 0 ? name : name.substring(space + 1), "enabled", true, "emailVerified", true, "credentials",
					List.of(Map.of("type", "password", "value", password, "temporary", false))))
			.retrieve()
			.toBodilessEntity()
			.getHeaders()
			.getLocation();
		String path = location == null ? "" : location.getPath();
		return path.substring(path.lastIndexOf('/') + 1);
	}

	/** Whether Keycloak accepts these credentials at all (a disabled account or a wrong password does not). */
	public boolean canSignIn(String email, String password) {
		try {
			signIn(email, password);
			return true;
		}
		catch (RestClientResponseException ex) {
			return false;
		}
	}

	/** Signs in with a password and returns the access token, as the browser would hold it. */
	public String signIn(String email, String password) {
		MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
		form.add("grant_type", "password");
		form.add("client_id", keycloak.confirmClientId());
		form.add("client_secret", keycloak.confirmClientSecret());
		form.add("username", email);
		form.add("password", password);
		form.add("scope", "openid");
		return token(form);
	}

	/**
	 * Adds a realm role, the way an operator does in the Keycloak console when the configuration gains a
	 * role. It needs the realm administrator, not TaskFlow's service account, which may only manage users.
	 */
	public void createRealmRole(String name, String description) {
		try {
			http.post()
				.uri(keycloak.adminRealmUrl() + "/roles")
				.header("Authorization", "Bearer " + realmAdminToken())
				.contentType(MediaType.APPLICATION_JSON)
				.body(Map.of("name", name, "description", description))
				.retrieve()
				.toBodilessEntity();
		}
		catch (RestClientResponseException ex) {
			if (ex.getStatusCode().value() != 409) {
				throw ex;
			}
		}
	}

	/** Grants an existing account a realm role, including one TaskFlow has no entry for. */
	public void grantRealmRole(String keycloakId, String name) {
		String token = realmAdminToken();
		Map<?, ?> role = http.get()
			.uri(keycloak.adminRealmUrl() + "/roles/{name}", name)
			.header("Authorization", "Bearer " + token)
			.accept(MediaType.APPLICATION_JSON)
			.retrieve()
			.body(Map.class);
		if (role == null || role.get("id") == null) {
			throw new IllegalStateException("The realm has no role " + name);
		}
		http.post()
			.uri(keycloak.adminRealmUrl() + "/users/{id}/role-mappings/realm", keycloakId)
			.header("Authorization", "Bearer " + token)
			.contentType(MediaType.APPLICATION_JSON)
			.body(List.of(Map.of("id", role.get("id"), "name", name)))
			.retrieve()
			.toBodilessEntity();
	}

	/** The container's bootstrap administrator, which may change the realm itself. */
	private String realmAdminToken() {
		MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
		form.add("grant_type", "password");
		form.add("client_id", "admin-cli");
		form.add("username", "admin");
		form.add("password", "admin");
		String masterTokenUri = keycloak.tokenUri().replace("/realms/" + keycloak.realm() + "/", "/realms/master/");
		TokenResponse response = http.post()
			.uri(masterTokenUri)
			.contentType(MediaType.APPLICATION_FORM_URLENCODED)
			.accept(MediaType.APPLICATION_JSON)
			.body(form)
			.retrieve()
			.body(TokenResponse.class);
		if (response == null || response.access_token() == null) {
			throw new IllegalStateException("Keycloak returned no administrator token");
		}
		return response.access_token();
	}

	private String serviceAccountToken() {
		MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
		form.add("grant_type", "client_credentials");
		form.add("client_id", keycloak.adminClientId());
		form.add("client_secret", keycloak.adminClientSecret());
		return token(form);
	}

	private String token(MultiValueMap<String, String> form) {
		TokenResponse response = http.post()
			.uri(keycloak.tokenUri())
			.contentType(MediaType.APPLICATION_FORM_URLENCODED)
			.accept(MediaType.APPLICATION_JSON)
			.body(form)
			.retrieve()
			.body(TokenResponse.class);
		if (response == null || response.access_token() == null) {
			throw new IllegalStateException("Keycloak returned no access token");
		}
		return response.access_token();
	}

	record TokenResponse(String access_token) {
	}

}
