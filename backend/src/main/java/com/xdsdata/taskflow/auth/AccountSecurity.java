package com.xdsdata.taskflow.auth;

import java.util.UUID;

import com.xdsdata.taskflow.auth.internal.KeycloakAccounts;
import com.xdsdata.taskflow.auth.internal.PasswordConfirmations;
import com.xdsdata.taskflow.auth.internal.PasswordPolicy;
import com.xdsdata.taskflow.common.Role;
import com.xdsdata.taskflow.common.error.BadRequestException;
import com.xdsdata.taskflow.users.User;
import com.xdsdata.taskflow.users.UserService;
import com.xdsdata.taskflow.users.UserStatus;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Public API of the auth module for privileged operations elsewhere: re-checking a password before a
 * sensitive action ("explicit authorization", claude.md §31), ending a user's sessions, and the account
 * changes that have to reach Keycloak as well as TaskFlow.
 * <p>
 * Each of these makes the change in Keycloak first and in TaskFlow second, so a Keycloak that is down or
 * refuses stops the whole operation with nothing written. The reverse gap — Keycloak changed, TaskFlow not —
 * closes by itself for the email address and the role, which TaskFlow reads back from every access token.
 */
@Service
public class AccountSecurity {

	private final UserService users;

	private final KeycloakAccounts keycloak;

	private final PasswordConfirmations passwordConfirmations;

	AccountSecurity(UserService users, KeycloakAccounts keycloak, PasswordConfirmations passwordConfirmations) {
		this.users = users;
		this.keycloak = keycloak;
		this.passwordConfirmations = passwordConfirmations;
	}

	/**
	 * @throws BadRequestException with a {@code currentPassword} field error when the password is wrong
	 * @throws com.xdsdata.taskflow.common.error.TooManyRequestsException after repeated wrong entries
	 */
	public void verifyPassword(UUID userId, String rawPassword) {
		passwordConfirmations.verify(users.getById(userId), rawPassword, "Your password is incorrect.");
	}

	/** Signs the user out everywhere: Keycloak sessions, access tokens and live connections all end. */
	@Transactional
	public void revokeAllSessions(UUID userId) {
		keycloak.logout(users.getById(userId));
		users.endSessions(userId);
	}

	/**
	 * Creates a Keycloak account with a starting password chosen by the IT Manager, and the TaskFlow profile
	 * that belongs to it. The Keycloak account is removed again if the surrounding transaction rolls back.
	 * @throws BadRequestException with {@code password} / {@code confirmPassword} field errors
	 */
	@Transactional
	public User createAccount(String name, String email, String password, String confirmation, Role role,
			String jobTitle) {
		PasswordPolicy.validate(password, confirmation, "password", "confirmPassword");
		String keycloakId = keycloak.createAccount(name, email, password, role);
		return users.create(keycloakId, name, email, role, jobTitle);
	}

	/** Corrects the sign-in email and the name, in Keycloak and in TaskFlow. */
	@Transactional
	public User updateAccountDetails(UUID userId, String name, String email, String jobTitle) {
		keycloak.updateAccount(users.getById(userId), name, email);
		return users.updateDetails(userId, name, email, jobTitle);
	}

	/** Changes the realm role the person's next access token will carry, and the one TaskFlow enforces. */
	@Transactional
	public User changeAccountRole(UUID userId, Role role) {
		User user = users.getById(userId);
		keycloak.changeRole(user, role);
		return users.changeRole(userId, role);
	}

	/** Activating or deactivating an account also decides whether Keycloak will let it sign in at all. */
	@Transactional
	public User changeAccountStatus(UUID userId, UserStatus status) {
		User user = users.getById(userId);
		keycloak.setEnabled(user, status == UserStatus.ACTIVE);
		return users.changeStatus(userId, status);
	}

	/**
	 * Replaces a user's password in Keycloak; they are signed out everywhere, so the new one has to be used.
	 * @throws BadRequestException with {@code newPassword} / {@code confirmPassword} field errors
	 */
	@Transactional
	public void setPassword(UUID userId, String newPassword, String confirmation) {
		PasswordPolicy.validate(newPassword, confirmation, "newPassword", "confirmPassword");
		User user = users.getById(userId);
		keycloak.setPassword(user, newPassword);
		revokeAllSessions(userId);
	}

	/**
	 * Removes the Keycloak account once the TaskFlow side of the deletion has been committed, so a deletion
	 * that fails halfway leaves the person able to sign in rather than locked out of an account that is
	 * still there.
	 */
	@Transactional
	public void deleteAccount(UUID userId) {
		keycloak.deleteAccountAfterCommit(users.getById(userId));
	}

}
