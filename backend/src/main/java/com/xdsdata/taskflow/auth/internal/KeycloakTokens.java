package com.xdsdata.taskflow.auth.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

import com.xdsdata.taskflow.common.AppProperties;
import com.xdsdata.taskflow.common.error.ServiceUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Talks to the realm's token endpoint for the two things TaskFlow needs from it:
 * <ul>
 * <li>the service-account token that authorizes {@link KeycloakAdminClient} (cached until shortly before it
 * expires, so account administration does not fetch a new one per call);</li>
 * <li>a password check for someone who is already signed in and is confirming a sensitive change, which is
 * the only place TaskFlow ever handles a password it did not generate.</li>
 * </ul>
 */
@Component
class KeycloakTokens {

	/** Fetch a new service-account token this long before the current one expires. */
	private static final Duration EARLY_RENEWAL = Duration.ofSeconds(30);

	private static final Logger log = LoggerFactory.getLogger(KeycloakTokens.class);

	private final RestClient http;

	private final AppProperties.Keycloak keycloak;

	private final Clock clock;

	private final AtomicReference<CachedToken> serviceAccountToken = new AtomicReference<>();

	KeycloakTokens(RestClient.Builder builder, AppProperties properties, Clock clock) {
		this.keycloak = properties.keycloak();
		this.clock = clock;
		this.http = builder.build();
	}

	/** Bearer token for the admin REST API, obtained with the admin client's own credentials. */
	String serviceAccountToken() {
		CachedToken cached = serviceAccountToken.get();
		Instant now = clock.instant();
		if (cached != null && cached.expiresAt().isAfter(now.plus(EARLY_RENEWAL))) {
			return cached.value();
		}
		MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
		form.add("grant_type", "client_credentials");
		form.add("client_id", keycloak.adminClientId());
		form.add("client_secret", requireSecret(keycloak.adminClientSecret(), "APP_KEYCLOAK_ADMIN_CLIENT_SECRET"));
		TokenResponse response = post(form, status -> {
			throw unavailable("The identity provider refused TaskFlow's credentials (HTTP " + status.value() + ").");
		});
		serviceAccountToken.set(new CachedToken(response.access_token(), now.plusSeconds(response.expires_in())));
		return response.access_token();
	}

	/**
	 * Checks a password against Keycloak without starting a session for it.
	 * @return false when Keycloak rejects the credentials or the account cannot sign in at all
	 */
	boolean passwordMatches(String username, String password) {
		if (username == null || password == null || password.isEmpty()) {
			return false;
		}
		MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
		form.add("grant_type", "password");
		form.add("client_id", keycloak.confirmClientId());
		form.add("client_secret", requireSecret(keycloak.confirmClientSecret(), "APP_KEYCLOAK_CONFIRM_CLIENT_SECRET"));
		form.add("username", username);
		form.add("password", password);
		// Nothing is read from the token, so ask for as little as possible.
		form.add("scope", "openid");
		return post(form, status -> {
			if (status.value() == 400 || status.value() == 401) {
				return null;
			}
			throw unavailable("The identity provider could not check the password (HTTP " + status.value() + ").");
		}) != null;
	}

	/** @param onError decides what a non-2xx answer means; returning null means "no token" */
	private TokenResponse post(MultiValueMap<String, String> form, ErrorHandler onError) {
		try {
			return http.post()
				.uri(keycloak.tokenUri())
				.contentType(MediaType.APPLICATION_FORM_URLENCODED)
				.accept(MediaType.APPLICATION_JSON)
				.body(form)
				.exchange((request, response) -> response.getStatusCode().is2xxSuccessful()
						? response.bodyTo(TokenResponse.class) : onError.apply(response.getStatusCode()));
		}
		catch (RestClientException ex) {
			log.warn("Could not reach the identity provider at {}", keycloak.tokenUri(), ex);
			throw unavailable("TaskFlow could not reach the identity provider.");
		}
	}

	private static String requireSecret(String secret, String name) {
		if (secret == null || secret.isBlank()) {
			throw new IllegalStateException(name + " must be set (see .env.example).");
		}
		return secret;
	}

	private static ServiceUnavailableException unavailable(String detail) {
		log.warn("{}", detail);
		return new ServiceUnavailableException("IDENTITY_PROVIDER_UNAVAILABLE",
				"Sign-in is temporarily unavailable. Please try again in a moment.");
	}

	@FunctionalInterface
	private interface ErrorHandler {

		TokenResponse apply(HttpStatusCode status);

	}

	private record CachedToken(String value, Instant expiresAt) {
	}

	/** Field names are those of the OAuth 2 token response. */
	record TokenResponse(String access_token, long expires_in) {
	}

}
