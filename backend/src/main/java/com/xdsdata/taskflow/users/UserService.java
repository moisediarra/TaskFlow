package com.xdsdata.taskflow.users;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.xdsdata.taskflow.common.Emails;
import com.xdsdata.taskflow.common.Permission;
import com.xdsdata.taskflow.common.Roles;
import com.xdsdata.taskflow.common.error.ConflictException;
import com.xdsdata.taskflow.common.error.NotFoundException;
import com.xdsdata.taskflow.users.internal.UserRepository;
import jakarta.persistence.EntityManager;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Public API of the users module: the profile side of an account, whose credentials live in Keycloak.
 * Authorization of account administration (details, role, status, deletion) is the caller's responsibility
 * (the management module), as is keeping Keycloak in step (the auth module).
 */
@Service
@Transactional(readOnly = true)
public class UserService {

	private final UserRepository users;

	private final ApplicationEventPublisher events;

	private final EntityManager entityManager;

	private final Clock clock;

	private final Roles roles;

	UserService(UserRepository users, ApplicationEventPublisher events, EntityManager entityManager, Clock clock,
			Roles roles) {
		this.users = users;
		this.events = events;
		this.entityManager = entityManager;
		this.clock = clock;
		this.roles = roles;
	}

	public Optional<User> findById(UUID id) {
		return users.findById(id);
	}

	public User getById(UUID id) {
		return users.findById(id).orElseThrow(() -> new NotFoundException("User"));
	}

	public Optional<User> findByEmail(String email) {
		return users.findByEmail(Emails.normalize(email));
	}

	/** Finds the profile of a Keycloak account, by the {@code sub} of its access token. */
	public Optional<User> findByKeycloakId(String keycloakId) {
		return users.findByKeycloakId(keycloakId);
	}

	public Optional<User> findActiveByEmail(String email) {
		return findByEmail(email).filter(User::isActive);
	}

	public List<User> findAllById(Collection<UUID> ids) {
		return users.findAllById(ids);
	}

	public ProfileDto getProfile(UUID id) {
		return ProfileDto.from(getById(id), roles);
	}

	/** @param keycloakId the realm account this profile belongs to */
	@Transactional
	public User create(String keycloakId, String name, String email, String role, String jobTitle) {
		if (users.existsByEmail(Emails.normalize(email))) {
			throw new ConflictException("EMAIL_TAKEN", "An account with this email already exists.", "email");
		}
		return users.save(new User(keycloakId, name, email, role, jobTitle));
	}

	/** Links a profile created before Keycloak, or outside TaskFlow, to its realm account. */
	@Transactional
	public User linkToKeycloak(UUID userId, String keycloakId) {
		User user = getById(userId);
		user.linkTo(keycloakId);
		return user;
	}

	@Transactional
	public ProfileDto updateProfile(UUID userId, String name, String jobTitle) {
		User user = getById(userId);
		user.updateProfile(name, jobTitle);
		return ProfileDto.from(user, roles);
	}

	@Transactional
	public User updateDetails(UUID userId, String name, String email, String jobTitle) {
		User user = getById(userId);
		requireEmailFree(userId, email);
		user.updateDetails(name, email, jobTitle);
		return user;
	}

	/** Takes over an email Keycloak reports for an account whose address was changed outside TaskFlow. */
	@Transactional
	public User changeEmail(UUID userId, String email) {
		User user = getById(userId);
		requireEmailFree(userId, email);
		user.changeEmail(email);
		return user;
	}

	private void requireEmailFree(UUID userId, String email) {
		users.findByEmail(Emails.normalize(email)).filter(other -> !other.getId().equals(userId)).ifPresent(other -> {
			throw new ConflictException("EMAIL_TAKEN", "An account with this email already exists.", "email");
		});
	}

	/** Loads the user and locks their row until the transaction ends (see {@link UserRepository#lockById}). */
	@Transactional
	public User lockForUpdate(UUID userId) {
		return users.lockById(userId).orElseThrow(() -> new NotFoundException("User"));
	}

	/**
	 * Signs the user out everywhere: every access token Keycloak has already issued them stops working, and
	 * open real-time connections are closed after commit. Their Keycloak sessions are ended by the auth module.
	 */
	@Transactional
	public void endSessions(UUID userId) {
		User user = getById(userId);
		// A token says only which second it was issued in, so the cutoff is the start of the next one: every
		// token that could have been issued before this moment is refused, at the price of also refusing one
		// issued in the same second just after it.
		users.revokeSessions(userId, clock.instant().plusSeconds(1).truncatedTo(ChronoUnit.SECONDS));
		// Re-read, so the entity in this transaction carries the moment that was written.
		entityManager.refresh(user);
		events.publishEvent(new UserSessionsEnded(userId));
	}

	/**
	 * Whether an access token issued at {@code issuedAt} is still from after the user was last signed out
	 * everywhere. Tokens carry whole seconds, so one issued in the same second as the sign-out is refused
	 * too; signing in again a second later works.
	 */
	public boolean isSessionCurrent(User user, Instant issuedAt) {
		Instant revokedAt = user.getSessionsRevokedAt();
		return revokedAt == null || issuedAt == null || !issuedAt.isBefore(revokedAt);
	}

	/**
	 * Removes the account row. Callers first take the user out of their projects and delete their Keycloak
	 * account; the database then deletes their notifications, unassigns their tasks and keeps their activity
	 * history without a link.
	 */
	@Transactional
	public void delete(UUID userId) {
		users.delete(getById(userId));
		users.flush();
	}

	@Transactional
	public User changeRole(UUID userId, String role) {
		User user = getById(userId);
		user.changeRole(role);
		return user;
	}

	@Transactional
	public User changeStatus(UUID userId, UserStatus status) {
		User user = getById(userId);
		user.changeStatus(status);
		return user;
	}

	/**
	 * Locks, for the current transaction, every active account whose role can administer accounts. The last
	 * of them cannot be demoted, deactivated or deleted, whatever the role is called.
	 */
	@Transactional
	public List<User> lockActiveAccountAdmins() {
		return users.lockByRoleInAndStatus(roles.namesWith(Permission.MANAGE_ACCOUNTS), UserStatus.ACTIVE);
	}

	/** Whether anyone can still administer accounts; false on an empty database, before the first one. */
	public boolean anyAccountAdminExists() {
		return users.existsByRoleInAndStatus(roles.namesWith(Permission.MANAGE_ACCOUNTS), UserStatus.ACTIVE);
	}

}
