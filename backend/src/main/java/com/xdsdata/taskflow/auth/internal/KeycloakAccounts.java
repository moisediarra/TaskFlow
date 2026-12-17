package com.xdsdata.taskflow.auth.internal;

import java.util.Optional;

import com.xdsdata.taskflow.common.Role;
import com.xdsdata.taskflow.common.error.ConflictException;
import com.xdsdata.taskflow.users.User;
import com.xdsdata.taskflow.users.UserService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Keycloak account changes expressed in terms of a TaskFlow profile, including what has to happen when the
 * surrounding database transaction does not end the way it was meant to.
 */
@Component
public class KeycloakAccounts {

	private static final Logger log = LoggerFactory.getLogger(KeycloakAccounts.class);

	private final KeycloakAdminClient admin;

	private final UserService users;

	KeycloakAccounts(KeycloakAdminClient admin, UserService users) {
		this.admin = admin;
		this.users = users;
	}

	/**
	 * Creates the realm account the new profile will belong to. If the transaction that was going to create
	 * that profile rolls back, the account is removed again, so a failed attempt does not leave the email
	 * address taken by an account nobody can reach.
	 */
	public String createAccount(String name, String email, String password, Role role) {
		String keycloakId = admin.createUser(name, email, password, role);
		onRollback(() -> {
			log.warn("Removing the Keycloak account {} again: creating its TaskFlow profile failed", keycloakId);
			admin.deleteUser(keycloakId);
		});
		return keycloakId;
	}

	public void updateAccount(User user, String name, String email) {
		admin.updateUser(keycloakIdOf(user), name, email);
	}

	public void changeRole(User user, Role role) {
		admin.assignRealmRole(keycloakIdOf(user), role, user.getRole());
	}

	public void setEnabled(User user, boolean enabled) {
		admin.setEnabled(keycloakIdOf(user), enabled);
	}

	public void setPassword(User user, String password) {
		admin.resetPassword(keycloakIdOf(user), password);
	}

	/** Ends the person's Keycloak sessions. A profile with no realm account has none to end. */
	public void logout(User user) {
		linkedId(user).ifPresent(admin::logout);
	}

	/** Deletes the realm account, but only once TaskFlow has committed its side of the deletion. */
	public void deleteAccountAfterCommit(User user) {
		linkedId(user).ifPresent(keycloakId -> afterCommit(() -> admin.deleteUser(keycloakId)));
	}

	/**
	 * The realm account behind a profile, linking the two if the profile predates Keycloak and an account
	 * with its email address exists.
	 */
	private String keycloakIdOf(User user) {
		return linkedId(user).orElseThrow(() -> new ConflictException("ACCOUNT_NOT_LINKED",
				"This account does not exist in the sign-in system yet, so it can't be changed here."));
	}

	private Optional<String> linkedId(User user) {
		if (user.getKeycloakId() != null) {
			return Optional.of(user.getKeycloakId());
		}
		Optional<String> found = admin.findIdByEmail(user.getEmail());
		found.ifPresent(keycloakId -> {
			log.info("Linked the TaskFlow profile {} to Keycloak account {}", user.getId(), keycloakId);
			users.linkToKeycloak(user.getId(), keycloakId);
		});
		return found;
	}

	private static void onRollback(Runnable action) {
		register(new TransactionSynchronization() {
			@Override
			public void afterCompletion(int status) {
				if (status == STATUS_ROLLED_BACK) {
					run(action, "undo a Keycloak change");
				}
			}
		});
	}

	private static void afterCommit(Runnable action) {
		register(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				run(action, "apply a Keycloak change");
			}
		});
	}

	private static void register(TransactionSynchronization synchronization) {
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.registerSynchronization(synchronization);
		}
		else {
			// No transaction to follow: an after-commit action is due now, and there is no rollback to undo.
			synchronization.afterCommit();
		}
	}

	/** Nothing useful can be reported from here, and failing would hide the real outcome. */
	private static void run(Runnable action, String what) {
		try {
			action.run();
		}
		catch (RuntimeException ex) {
			log.error("Could not {} after the transaction finished; Keycloak and TaskFlow may disagree", what, ex);
		}
	}

}
