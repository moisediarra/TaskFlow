package com.xdsdata.taskflow.auth.internal;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.xdsdata.taskflow.common.AppProperties;
import com.xdsdata.taskflow.common.Emails;
import com.xdsdata.taskflow.common.Role;
import com.xdsdata.taskflow.common.Roles;
import com.xdsdata.taskflow.common.error.ConflictException;
import com.xdsdata.taskflow.common.error.UnauthorizedException;
import com.xdsdata.taskflow.users.User;
import com.xdsdata.taskflow.users.UserService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Turns the Keycloak account behind an access token into the TaskFlow profile that owns the work.
 * <p>
 * Who decides what:
 * <ul>
 * <li>Keycloak owns the <em>email address</em>, the <em>role</em> and whether the account can sign in at
 * all; all three are read from the token on every request, so a change made in Keycloak's own console
 * reaches TaskFlow as soon as the person's next token does.</li>
 * <li>TaskFlow owns the <em>display name</em> and <em>job title</em>, which people edit on their profile
 * page; the token only supplies them when the profile is first created.</li>
 * </ul>
 * A profile is created the first time someone signs in. A profile that predates Keycloak, or one created by
 * the IT Manager moments earlier, is claimed by its Keycloak account instead of being duplicated: by
 * {@code sub} if it already carries one, otherwise by email address, and then only if Keycloak has verified
 * that address, so that registering an unverified look-alike cannot take over somebody's work.
 */
@Component
class KeycloakIdentities {

	private static final Logger log = LoggerFactory.getLogger(KeycloakIdentities.class);

	private static final int MAX_NAME_LENGTH = 100;

	private final UserService users;

	private final KeycloakAdminClient keycloak;

	private final Roles roles;

	KeycloakIdentities(UserService users, KeycloakAdminClient keycloak, Roles roles) {
		this.users = users;
		this.keycloak = keycloak;
		this.roles = roles;
	}

	/**
	 * @return the profile of the account the token was issued to, creating or claiming it if needed
	 * @throws UnauthorizedException when the token describes an account TaskFlow cannot use
	 */
	@Transactional
	User resolve(Jwt jwt) {
		String subject = jwt.getSubject();
		if (subject == null || subject.isBlank()) {
			throw invalid("This sign-in could not be completed.");
		}
		String email = Emails.normalize(require(jwt.getClaimAsString("email"), subject,
				"The account has no email address. Ask your IT Manager to add one."));
		String role = roleOf(jwt);

		Optional<User> linked = users.findByKeycloakId(subject);
		if (linked.isPresent()) {
			return synchronize(linked.get(), email, role);
		}
		Optional<User> byEmail = users.findByEmail(email);
		if (byEmail.isPresent()) {
			return claim(byEmail.get(), subject, jwt, email, role);
		}
		return create(subject, email, role, jwt);
	}

	/** Keycloak's copy wins for the two fields it owns; nothing is written while they already agree. */
	private User synchronize(User user, String email, String role) {
		if (!user.getEmail().equals(email)) {
			try {
				users.changeEmail(user.getId(), email);
			}
			catch (ConflictException ex) {
				log.warn("Keycloak account {} uses the email {}, which belongs to another TaskFlow profile",
						user.getKeycloakId(), email);
				throw invalid("This email address is already used by another account. Ask your IT Manager for help.");
			}
		}
		if (!user.getRole().equals(role)) {
			users.changeRole(user.getId(), role);
		}
		return user;
	}

	private User claim(User existing, String subject, Jwt jwt, String email, String role) {
		if (existing.getKeycloakId() != null) {
			// Two Keycloak accounts share one email address; neither may silently take the other's work.
			log.warn("Keycloak account {} has the same email as account {}", subject, existing.getKeycloakId());
			throw invalid("This email address is already used by another account. Ask your IT Manager for help.");
		}
		if (!Boolean.TRUE.equals(jwt.getClaim("email_verified"))) {
			throw invalid("Please confirm your email address, then sign in again.");
		}
		log.info("Linked the TaskFlow profile {} to Keycloak account {}", existing.getId(), subject);
		return synchronize(users.linkToKeycloak(existing.getId(), subject), email, role);
	}

	private User create(String subject, String email, String role, Jwt jwt) {
		// An access token outlives the account it was issued to by up to its lifetime. Creating a profile is
		// the one moment where that matters, so the realm is asked whether the account is still there.
		if (!keycloak.accountExists(subject)) {
			log.info("Refused a token for the Keycloak account {}, which no longer exists", subject);
			throw invalid("Your session has ended. Please sign in again.");
		}
		try {
			User created = users.create(subject, displayName(jwt, email), email, role, null);
			log.info("Created a TaskFlow profile for Keycloak account {}", subject);
			return created;
		}
		catch (ConflictException | DataIntegrityViolationException ex) {
			// Two requests of a first sign-in raced; the other one won.
			return users.findByKeycloakId(subject)
				.orElseThrow(() -> invalid("This email address is already used by another account."));
		}
	}

	/**
	 * The most privileged configured role the realm grants, by {@link Role#rank()}; an account granted none
	 * of them — which is what registering through Keycloak gives — gets {@code app.default-role}. A realm
	 * role that is not in the catalog is ignored, so roles can be used for other purposes in the same realm.
	 */
	private String roleOf(Jwt jwt) {
		return roles.mostPrivileged(realmRoles(jwt)).orElseGet(roles::defaultRole).name();
	}

	private static Collection<String> realmRoles(Jwt jwt) {
		if (jwt.getClaim("realm_access") instanceof Map<?, ?> realmAccess
				&& realmAccess.get("roles") instanceof Collection<?> roles) {
			return roles.stream().filter(String.class::isInstance).map(String.class::cast).toList();
		}
		return List.of();
	}

	/** Keycloak's full name, else its parts, else the part of the email before the {@code @}. */
	private static String displayName(Jwt jwt, String email) {
		String name = jwt.getClaimAsString("name");
		if (isBlank(name)) {
			name = join(jwt.getClaimAsString("given_name"), jwt.getClaimAsString("family_name"));
		}
		if (isBlank(name)) {
			name = jwt.getClaimAsString("preferred_username");
		}
		if (isBlank(name) || name.contains("@")) {
			name = email.substring(0, email.indexOf('@'));
		}
		name = name.trim();
		return name.length() > MAX_NAME_LENGTH ? name.substring(0, MAX_NAME_LENGTH) : name;
	}

	private static String join(String first, String last) {
		return ((first == null ? "" : first) + " " + (last == null ? "" : last)).trim();
	}

	private static boolean isBlank(String value) {
		return value == null || value.isBlank();
	}

	private static String require(String value, String subject, String message) {
		if (isBlank(value)) {
			log.warn("Keycloak account {} is missing a claim TaskFlow needs: {}", subject, message);
			throw invalid(message);
		}
		return value;
	}

	private static UnauthorizedException invalid(String message) {
		return new UnauthorizedException("IDENTITY_UNUSABLE", message);
	}

}
