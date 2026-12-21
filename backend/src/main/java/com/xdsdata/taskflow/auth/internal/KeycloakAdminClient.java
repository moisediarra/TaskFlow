package com.xdsdata.taskflow.auth.internal;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import com.xdsdata.taskflow.common.AppProperties;
import com.xdsdata.taskflow.common.error.ConflictException;
import com.xdsdata.taskflow.common.error.ServiceUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClient.RequestHeadersSpec;
import org.springframework.web.client.RestClientException;

/**
 * The realm's user administration, as used by the IT Manager's Users page: Keycloak holds the accounts and
 * their credentials, TaskFlow holds the profile and the work. Every call carries the admin client's
 * service-account token, which is granted only the {@code manage-users} realm-management role.
 * <p>
 * TaskFlow's three roles exist as realm roles of the same name, and a person has exactly one of them.
 */
@Component
class KeycloakAdminClient {

	private static final Logger log = LoggerFactory.getLogger(KeycloakAdminClient.class);

	private static final String USERS = "/users";

	private static final ParameterizedTypeReference<List<KeycloakUser>> USER_LIST = new ParameterizedTypeReference<>() {
	};

	private static final ParameterizedTypeReference<List<KeycloakRole>> ROLE_LIST = new ParameterizedTypeReference<>() {
	};

	private final RestClient http;

	/** Realm role ids do not change while the realm exists, so each is looked up once. */
	/** Realm role name to its id, filled in as roles are met; see {@link #realmRoleId}. */
	private final Map<String, String> roleIds = new ConcurrentHashMap<>();

	KeycloakAdminClient(RestClient.Builder builder, KeycloakTokens tokens, AppProperties properties) {
		this.http = builder.baseUrl(properties.keycloak().adminRealmUrl()).requestInterceptor((request, body, chain) -> {
			request.getHeaders().setBearerAuth(tokens.serviceAccountToken());
			return chain.execute(request, body);
		}).build();
	}

	/**
	 * Creates an enabled account whose password works straight away, and gives it {@code role}.
	 * @return the Keycloak id of the new account
	 * @throws ConflictException when the email already belongs to an account
	 */
	String createUser(String name, String email, String password, String role) {
		Map<String, Object> body = Map.of("username", email, "email", email, "firstName", firstName(name), "lastName",
				lastName(name), "enabled", true, "emailVerified", true, "credentials", List.of(credential(password)));
		URI location = call("create the account",
				() -> http.post()
					.uri(USERS)
					.contentType(MediaType.APPLICATION_JSON)
					.body(body)
					.exchange((request, response) -> {
						if (response.getStatusCode().value() == 409) {
							throw new ConflictException("EMAIL_TAKEN", "An account with this email already exists.",
									"email");
						}
						if (!response.getStatusCode().is2xxSuccessful()) {
							throw refused("create the account", response.getStatusCode().value());
						}
						return response.getHeaders().getLocation();
					}));
		String path = location == null ? "" : location.getPath();
		String id = path.substring(path.lastIndexOf('/') + 1);
		if (id.isBlank()) {
			throw refused("create the account", 0);
		}
		assignRealmRole(id, role, null);
		return id;
	}

	/** Corrects the sign-in email (which is also the username) and the name Keycloak shows. */
	void updateUser(String keycloakId, String name, String email) {
		Map<String, Object> body = Map.of("username", email, "email", email, "firstName", firstName(name), "lastName",
				lastName(name), "emailVerified", true);
		call("update the account",
				() -> http.put()
					.uri(USERS + "/{id}", keycloakId)
					.contentType(MediaType.APPLICATION_JSON)
					.body(body)
					.exchange((request, response) -> {
						if (response.getStatusCode().value() == 409) {
							throw new ConflictException("EMAIL_TAKEN", "An account with this email already exists.",
									"email");
						}
						if (!response.getStatusCode().is2xxSuccessful()) {
							throw refused("update the account", response.getStatusCode().value());
						}
						return null;
					}));
	}

	/**
	 * Whether the realm still has this account. Asked before a profile is created for a token, so one issued
	 * shortly before an account was deleted cannot bring that person back with a fresh, empty profile.
	 */
	boolean accountExists(String keycloakId) {
		return Boolean.TRUE.equals(call("look up the account",
				() -> http.get().uri(USERS + "/{id}", keycloakId).exchange((request, response) -> {
					if (response.getStatusCode().value() == 404) {
						return false;
					}
					if (!response.getStatusCode().is2xxSuccessful()) {
						throw refused("look up the account", response.getStatusCode().value());
					}
					return true;
				})));
	}

	/** A disabled account cannot sign in, and Keycloak stops issuing tokens for it. */
	void setEnabled(String keycloakId, boolean enabled) {
		execute("change the account status", http.put()
			.uri(USERS + "/{id}", keycloakId)
			.contentType(MediaType.APPLICATION_JSON)
			.body(Map.of("enabled", enabled)));
	}

	/** Replaces the password; it is usable immediately rather than only until a forced change. */
	void resetPassword(String keycloakId, String password) {
		execute("set the password", http.put()
			.uri(USERS + "/{id}/reset-password", keycloakId)
			.contentType(MediaType.APPLICATION_JSON)
			.body(credential(password)));
	}

	/** Moves the account from {@code previous} to {@code role}; {@code previous} may be null. */
	void assignRealmRole(String keycloakId, String role, String previous) {
		if (previous != null && !previous.equals(role)) {
			execute("change the role", http.method(HttpMethod.DELETE)
				.uri(USERS + "/{id}/role-mappings/realm", keycloakId)
				.contentType(MediaType.APPLICATION_JSON)
				.body(List.of(realmRole(previous, keycloakId))));
		}
		execute("change the role", http.post()
			.uri(USERS + "/{id}/role-mappings/realm", keycloakId)
			.contentType(MediaType.APPLICATION_JSON)
			.body(List.of(realmRole(role, keycloakId))));
	}

	/** Ends every Keycloak session of the account, so no further access token can be minted for it. */
	void logout(String keycloakId) {
		execute("sign the account out", http.post().uri(USERS + "/{id}/logout", keycloakId));
	}

	/** Deleting an account that is already gone is not an error: the end state is what matters. */
	void deleteUser(String keycloakId) {
		call("delete the account", () -> http.delete().uri(USERS + "/{id}", keycloakId).exchange((request, response) -> {
			int status = response.getStatusCode().value();
			if (status != 404 && !response.getStatusCode().is2xxSuccessful()) {
				throw refused("delete the account", status);
			}
			return null;
		}));
	}

	Optional<String> findIdByEmail(String email) {
		List<KeycloakUser> found = call("look up the account",
				() -> http.get()
					.uri(builder -> builder.path(USERS).queryParam("email", email).queryParam("exact", true).build())
					.accept(MediaType.APPLICATION_JSON)
					.retrieve()
					.body(USER_LIST));
		return found == null || found.isEmpty() ? Optional.empty() : Optional.ofNullable(found.get(0).id());
	}

	private Map<String, Object> realmRole(String role, String keycloakId) {
		return Map.of("id", realmRoleId(role, keycloakId), "name", role);
	}

	/**
	 * Realm roles are named in a mapping by id as well as by name. The ids are read through the account the
	 * change is about — the roles it has, plus the ones it could be given — rather than from the realm's
	 * role list, so the service account needs no permission to read the realm itself.
	 */
	private String realmRoleId(String role, String keycloakId) {
		String known = roleIds.get(role);
		if (known != null) {
			return known;
		}
		for (String mappings : List.of("/role-mappings/realm", "/role-mappings/realm/available")) {
			List<KeycloakRole> found = call("look up the role",
					() -> http.get()
						.uri(USERS + "/{id}" + mappings, keycloakId)
						.accept(MediaType.APPLICATION_JSON)
						.retrieve()
						.body(ROLE_LIST));
			remember(found);
		}
		String id = roleIds.get(role);
		if (id == null) {
			throw new IllegalStateException("The Keycloak realm has no \"" + role
					+ "\" role. Every role in app.roles needs a realm role of the same name: add it in the "
					+ "Keycloak admin console under Realm roles, or import the TaskFlow realm.");
		}
		return id;
	}

	private void remember(List<KeycloakRole> found) {
		if (found == null) {
			return;
		}
		for (KeycloakRole realmRole : found) {
			// Every realm role is remembered, not only the configured ones: the catalog can gain a role at
			// any time, and a name that is not in it is simply never asked for.
			if (realmRole.name() != null && realmRole.id() != null) {
				roleIds.put(realmRole.name(), realmRole.id());
			}
		}
	}

	private static Map<String, Object> credential(String password) {
		return Map.of("type", "password", "value", password, "temporary", false);
	}

	/** Runs a call whose only expected outcome is success and which returns nothing. */
	private void execute(String action, RequestHeadersSpec<?> request) {
		call(action, () -> request.exchange((req, response) -> {
			if (!response.getStatusCode().is2xxSuccessful()) {
				throw refused(action, response.getStatusCode().value());
			}
			return null;
		}));
	}

	/** Turns "Keycloak is unreachable" into the same friendly error as "Keycloak said no". */
	private static <T> T call(String action, Call<T> request) {
		try {
			return request.run();
		}
		catch (RestClientException ex) {
			log.warn("Could not reach the identity provider to {}", action, ex);
			throw unavailable(action);
		}
	}

	private static ServiceUnavailableException refused(String action, int status) {
		log.warn("The identity provider refused to {} (HTTP {})", action, status);
		return unavailable(action);
	}

	private static ServiceUnavailableException unavailable(String action) {
		return new ServiceUnavailableException("IDENTITY_PROVIDER_UNAVAILABLE",
				"TaskFlow could not " + action + " right now. Please try again in a moment.");
	}

	/**
	 * TaskFlow stores one full name; Keycloak keeps a first and a last name, and wants both. A name of one
	 * word therefore becomes both, rather than leaving an account Keycloak treats as half finished. Only
	 * Keycloak's own screens show these; TaskFlow always displays the name as the person wrote it.
	 */
	static String firstName(String name) {
		String trimmed = name.trim();
		int space = trimmed.indexOf(' ');
		return space < 0 ? trimmed : trimmed.substring(0, space);
	}

	static String lastName(String name) {
		String trimmed = name.trim();
		int space = trimmed.indexOf(' ');
		String rest = space < 0 ? "" : trimmed.substring(space + 1).trim();
		return rest.isEmpty() ? trimmed : rest;
	}

	@FunctionalInterface
	private interface Call<T> {

		T run();

	}

	record KeycloakUser(String id) {
	}

	record KeycloakRole(String id, String name) {
	}

}
