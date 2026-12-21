package com.xdsdata.taskflow.common;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Application settings bound from the {@code app.*} properties (see application.yml).
 */
@ConfigurationProperties("app")
public record AppProperties(
		String frontendUrl,
		List<String> allowedOrigins,
		String timezone,
		Map<String, RoleDefinition> roles,
		String defaultRole,
		boolean rateLimitEnabled,
		Keycloak keycloak,
		Bootstrap bootstrap,
		Seed seed,
		Workload workload,
		Notifications notifications) {

	public AppProperties {
		allowedOrigins = allowedOrigins == null ? List.of() : List.copyOf(allowedOrigins);
		roles = roles == null ? Map.of() : Map.copyOf(roles);
	}

	/**
	 * One entry of {@code app.roles}. The property key is the role's name, which is also the name of the
	 * Keycloak realm role that grants it; see {@link Roles} for how these are read and checked.
	 *
	 * @param label how the role is shown to people; the name is used when this is left out
	 * @param description one line explaining the role, shown where an account's role is chosen
	 * @param rank which role wins when an account holds several; higher is more privileged
	 * @param permissions names from {@link Permission}
	 */
	public record RoleDefinition(String label, String description, Integer rank, List<String> permissions) {

		public RoleDefinition {
			permissions = permissions == null ? List.of() : List.copyOf(permissions);
		}

	}

	/**
	 * Keycloak is the identity provider: it owns credentials, sign-in, registration and password resets,
	 * while TaskFlow keeps profiles, roles and the work itself.
	 *
	 * @param issuerUri public realm URL, exactly as it appears in the {@code iss} claim of an access token;
	 * this is also the URL the browser is sent to
	 * @param internalUrl how this server reaches Keycloak (server-to-server), without the realm path; blank
	 * means "the same host as {@code issuerUri}", which is the case outside Docker
	 * @param audience value every access token must carry in its {@code aud} claim, so a token minted for
	 * another application is not accepted here; blank turns the check off
	 * @param webClientId public client the single-page app signs in with (Authorization Code + PKCE)
	 * @param adminClientId confidential client whose service account administers realm users
	 * @param confirmClientId confidential client used only to re-check a password someone just typed
	 */
	public record Keycloak(String issuerUri, String internalUrl, String audience, String webClientId,
			String adminClientId, String adminClientSecret, String confirmClientId, String confirmClientSecret) {

		public Keycloak {
			issuerUri = trimTrailingSlash(issuerUri);
			internalUrl = trimTrailingSlash(internalUrl);
		}

		/** Realm name, the last segment of the issuer URL. */
		public String realm() {
			String issuer = require(issuerUri, "KEYCLOAK_ISSUER_URI");
			return issuer.substring(issuer.lastIndexOf('/') + 1);
		}

		/** Realm URL for server-to-server calls; the same as {@link #issuerUri()} unless Keycloak is proxied. */
		public String internalRealmUrl() {
			String issuer = require(issuerUri, "KEYCLOAK_ISSUER_URI");
			return internalUrl == null || internalUrl.isBlank() ? issuer : internalUrl + "/realms/" + realm();
		}

		public String jwkSetUri() {
			return internalRealmUrl() + "/protocol/openid-connect/certs";
		}

		public String tokenUri() {
			return internalRealmUrl() + "/protocol/openid-connect/token";
		}

		/** Base URL of the realm's admin REST API. */
		public String adminRealmUrl() {
			String base = internalRealmUrl();
			return base.substring(0, base.lastIndexOf("/realms/")) + "/admin/realms/" + realm();
		}

		/** Base URL of the Keycloak server, as the browser reaches it. */
		public String publicAuthServerUrl() {
			String issuer = require(issuerUri, "KEYCLOAK_ISSUER_URI");
			return issuer.substring(0, issuer.lastIndexOf("/realms/"));
		}

		/** Where people manage their own credentials and sign-in details (Keycloak's Account Console). */
		public String accountUrl() {
			return require(issuerUri, "KEYCLOAK_ISSUER_URI") + "/account";
		}

		private static String require(String value, String name) {
			if (value == null || value.isBlank()) {
				throw new IllegalStateException(name + " must be set (see .env.example).");
			}
			return value;
		}

		private static String trimTrailingSlash(String value) {
			return value != null && value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
		}

	}

	/** @param adminRole name of the role it gets; it must grant {@link Permission#MANAGE_ACCOUNTS} */
	public record Bootstrap(String adminEmail, String adminPassword, String adminName, String adminRole) {
	}

	public record Seed(boolean demo, String demoPassword) {
	}

	public record Workload(int activeTaskWarning, int overdueTaskWarning) {
	}

	public record Notifications(Duration deadlineSweepInterval, boolean sweepEnabled) {
	}

}
