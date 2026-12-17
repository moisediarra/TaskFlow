package com.xdsdata.taskflow.auth.internal;

import com.xdsdata.taskflow.common.AppProperties;
import com.xdsdata.taskflow.common.AuthUser;
import com.xdsdata.taskflow.users.ProfileDto;
import com.xdsdata.taskflow.users.UserService;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * What is left of authentication in TaskFlow now that Keycloak owns it: where the browser should go to sign
 * in, and who it ended up signing in as. Registration, sign-in, sign-out and password changes all happen in
 * Keycloak.
 */
@RestController
@RequestMapping("/api/auth")
class AuthController {

	private final UserService users;

	private final AppProperties.Keycloak keycloak;

	AuthController(UserService users, AppProperties properties) {
		this.users = users;
		this.keycloak = properties.keycloak();
	}

	/**
	 * Everything the single-page app needs to start a sign-in. Served without a token, by design: these are
	 * public parameters of the realm, and reading them from here means the app is configured once, for the
	 * server, rather than built again for each environment.
	 */
	@GetMapping("/config")
	ResponseEntity<AuthConfig> config() {
		return ResponseEntity.ok()
			.cacheControl(CacheControl.maxAge(java.time.Duration.ofMinutes(5)).cachePublic())
			.body(new AuthConfig(keycloak.publicAuthServerUrl(), keycloak.realm(), keycloak.webClientId(),
					keycloak.accountUrl()));
	}

	@GetMapping("/me")
	ProfileDto me(@AuthenticationPrincipal AuthUser user) {
		return users.getProfile(user.id());
	}

	/**
	 * @param accountUrl Keycloak's Account Console, where people change their own password and sign-in email
	 */
	record AuthConfig(String authServerUrl, String realm, String clientId, String accountUrl) {
	}

}
