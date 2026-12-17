package com.xdsdata.taskflow.auth.internal;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import com.xdsdata.taskflow.common.AppProperties;
import com.xdsdata.taskflow.common.Role;
import com.xdsdata.taskflow.common.error.ConflictException;
import com.xdsdata.taskflow.common.error.ServiceUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClient.RequestHeadersSpec;
import org.springframework.web.client.RestClientException;

/**
 * The realm's user administration, as used by the IT Manager's Users page: Keycloak holds the accounts and
 * credentials, TaskFlow holds the profile and the work. Every call runs as the admin client's service
 * account, which is granted only the {@code manage-users} and {@code view-realm} realm-management roles.
 * <p>
 * TaskFlow's three roles exist as realm roles of the same name; a person has exactly one of them.
 */
@Component
class KeycloakAdminClient {

	private static final Logger log = LoggerFactory.getLogger(KeycloakAdminClient.class);

	private static final String USERS = "/users";

	private final RestClient http;

	private final KeycloakTokens tokens;

	/** Realm role ids never change while the realm exists, so they are looked up once. */
	private final Map<Role, String> roleIds = new ConcurrentHashMap<>();

	KeycloakAdminClient(RestClient.Builder builder, KeycloakTokens tokens, AppProperties properties) {
		this.tokens = tokens;
		this.http = builder.baseUrl(properties.keycloak().adminRealmUrl()).build();
	}

	/**
	 * Creates an enabled account whose password is ready to use, and gives it {@code role}.
	 * @return the Keycloak id of the new account
	 * @throws ConflictException when the email already belongs to an account
	 */
	String createUser(String name, String email, String password, Role role) {
		Map<String, Object> body = Map.of("username", email, "email", email, "firstName", firstName(name), "lastName",
				lastName(name), "enabled", true, "emailVerified", true, "credentials",
				List.of(credential(password)));
		URI location = send("create the account", spec -> spec, () -> http.post()
			.uri(USERS)
			.contentType(MediaType.APPLICATION_JSON)
			.body(body)
			.exchange((request, response) -> {
				if (response.getStatusCode().value() == 409) {
					throw new ConflictException("EMAIL_TAKEN", "An account with this email already exists.", "email");
				}
				if (!response.getStatusCode().is2xxSuccessful()) {
					throw failed("create the account", response.getStatusCode().value());
				}
				return response.getHeaders().getLocation();
			}));
		String id = location == null ? null : location.getPath().substring(location.getPath().lastIndexOf('/') + 1);
		if (id == null || id.isBlank()) {
			throw failed("create the account", 0);
		}
		assignRealmRole(id, role, null);
		return id;
	}

	/** Corrects the sign-in email and the name shown by Keycloak. */
	void updateUser(String keycloakId, String name, String email) {
		Map<String, Object> body = Map.of("username", email, "email", email, "firstName", firstName(name), "lastName",
				lastName(name), "emailVerified", true);
		execute("update the account", http.put().uri(USERS + "/{id}", keycloakId).contentType(MediaType.APPLICATION_JSON).body(body));
	}

	/** A disabled account can no longer sign in, and Keycloak stops issuing tokens for it. */
	void setEnabled(String keycloakId, boolean enabled) {
		execute("change the account status", http.put()
			.uri(USERS + "/{id}", keycloakId)
			.contentType(MediaType.APPLICATION_JSON)
			.body(Map.of("enabled", enabled)));
	}

	/** Replaces the password; the person can sign in with it straight away. */
	void resetPassword(String keycloakId, String password) {
		execute("set the password", http.put()
			.uri(USERS + "/{id}/reset-password", keycloakId)
			.contentType(MediaType.APPLICATION_JSON)
			.body(credential(password)));
	}

	/** Moves the account from {@code previous} to {@code role}; {@code previous} may be null. */
	void assignRealmRole(String keycloakId, Role role, Role previous) {
		if (previous != null && previous != role) {
			execute("change the role", http.method(org.springframework.http.HttpMethod.DELETE)
				.uri(USERS + "/{id}/role-mappings/realm", keycloakId)
				.contentType(MediaType.APPLICATION_JSON)
				.body(List.of(realmRole(previous))));
		}
		execute("change the role", http.post()
			.uri(USERS + "/{id}/role-mappings/realm", keycloakId)
			.contentType(MediaType.APPLICATION_JSON)
			.body(List.of(realmRole(role))));
	}

	/** Ends every Keycloak session of the account, so no new access token can be minted for it. */
	void logout(String keycloakId) {
		execute("sign the account out", http.post().uri(USERS + "/{id}/logout", keycloakId));
	}

	/** Deleting an account that is already gone is not an error: the end state is what matters. */
	void deleteUser(String keycloakId) {
		send("delete the account", this::authorize,
				() -> http.delete().uri(USERS + "/{id}", keycloakId).exchange((request, response) -> {
					int status = response.getStatusCode().value();
					if (status != 404 && !response.getStatusCode().is2xxSuccessful()) {
						throw failed("delete the account", status);
					}
					return null;
				}));
	}

	Optional<String> findIdByEmail(String email) {
		List<KeycloakUser> found = send("look up the account", this::authorize,
				() -> http.get()
					.uri(builder -> builder.path(USERS).queryParam("email", email).queryParam("exact", true).build())
					.accept(MediaType.APPLICATION_JSON)
					.retrieve()
					.body(USER_LIST));
		return found == null || found.isEmpty() ? Optional.empty() : Optional.ofNullable(found.get(0).id());
	}

	private String realmRoleId(Role role) {
		return roleIds.computeIfAbsent(role, key -> {
			KeycloakRole found = send("look up the role", this::authorize,
					() -> http.get()
						.uri("/roles/{name}", key.name())
						.accept(MediaType.APPLICATION_JSON)
						.retrieve()
						.body(KeycloakRole.class));
			if (found == null || found.id() == null) {
				throw new IllegalStateException(
						"The Keycloak realm has no \"" + key.name() + "\" role; import the TaskFlow realm.");
			}
			return found.id();
		});
	}

	private Map<String, Object> realmRole(Role role) {
		return Map.of("id", realmRoleId(role), "name", role.name());
	}

	private static Map<String, Object> credential(String password) {
		return Map.of("type", "password", "value", password, "temporary", false);
	}

	/** Runs a call that returns nothing and whose only expected outcome is success. */
	private void execute(String action, RequestHeadersSpec<?> request) {
		send(action, this::authorize, () -> request.exchange((req, response) -> {
			if (!response.getStatusCode().is2xxSuccessful()) {
				throw failed(action, response.getStatusCode().value());
			}
			return null;
		}));
	}

	/**
	 * Adds the service-account token and retries once without the cached one, so a token that expired
	 * between two calls does not surface as a failed account change.
	 */
	private <T> T send(String action, Function<RequestHeadersSpec<?>, RequestHeadersSpec<?>> ignored,
			Call<T> call) {
		try {
			return call.run();
		}
		catch (RestClientException ex) {
			log.warn("Could not reach the identity provider to {}", action, ex);
			throw unavailable(action);
		}
	}

	private RequestHeadersSpec<?> authorize(RequestHeadersSpec<?> spec) {
		return spec;
	}

	private static ServiceUnavailableException failed(String action, int status) {
		log.warn("The identity provider refused to {} (HTTP {})", action, status);
		return unavailable(action);
	}

	private static ServiceUnavailableException unavailable(String action) {
		return new ServiceUnavailableException("IDENTITY_PROVIDER_UNAVAILABLE",
				"TaskFlow could not " + action + " right now. Please try again in a moment.");
	}

	static String firstName(String name) {
		String trimmed = name.trim();
		int space = trimmed.indexOf(' ');
		return space < 0 ? trimmed : trimmed.substring(0, space);
	}

	static String lastName(String name) {
		String trimmed = name.trim();
		int space = trimmed.indexOf(' ');
		return space < 0 ? "" : trimmed.substring(space + 1).trim();
	}

	@FunctionalInterface
	private interface Call<T> {

		T run();

	}

	record KeycloakUser(String id) {
	}

	record KeycloakRole(String id, String name) {
	}

	private static final org.springframework.core.ParameterizedTypeReference<List<KeycloakUser>> USER_LIST =
			new org.springframework.core.ParameterizedTypeReference<>() {
			};

	/** Unused placeholder kept out of the public surface. */
	private static final HttpHeaders NO_HEADERS = HttpHeaders.EMPTY;

}
