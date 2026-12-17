package com.xdsdata.taskflow.auth.internal;

import java.util.Optional;

import com.xdsdata.taskflow.common.AppProperties;
import com.xdsdata.taskflow.common.Role;
import com.xdsdata.taskflow.common.error.ApiException;
import com.xdsdata.taskflow.users.User;
import com.xdsdata.taskflow.users.UserService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Self-registration never grants IT Manager rights, so the first IT Manager is created from
 * APP_BOOTSTRAP_ADMIN_EMAIL / APP_BOOTSTRAP_ADMIN_PASSWORD while no active IT Manager exists. The account is
 * created in Keycloak and in TaskFlow together; if Keycloak already has one with that email, its existing
 * password is kept and only the TaskFlow profile is added.
 */
@Component
@Order(1)
class AdminBootstrap implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);

	private final UserService users;

	private final KeycloakAdminClient keycloak;

	private final KeycloakAccounts accounts;

	private final TransactionTemplate transaction;

	private final AppProperties properties;

	AdminBootstrap(UserService users, KeycloakAdminClient keycloak, KeycloakAccounts accounts,
			TransactionTemplate transaction, AppProperties properties) {
		this.users = users;
		this.keycloak = keycloak;
		this.accounts = accounts;
		this.transaction = transaction;
		this.properties = properties;
	}

	@Override
	public void run(ApplicationArguments args) {
		AppProperties.Bootstrap bootstrap = properties.bootstrap();
		String email = bootstrap == null ? null : bootstrap.adminEmail();
		String password = bootstrap == null ? null : bootstrap.adminPassword();
		if (email == null || email.isBlank() || password == null || password.isBlank()) {
			if (!users.anyItManagerExists()) {
				log.warn("No IT Manager account exists. Set APP_BOOTSTRAP_ADMIN_EMAIL and "
						+ "APP_BOOTSTRAP_ADMIN_PASSWORD to create one.");
			}
			return;
		}
		Optional<User> profile = users.findByEmail(email);
		if (profile.isPresent()) {
			if (needsKeycloakAccount(profile.get())) {
				adopt(profile.get(), password);
			}
			else if (!users.anyItManagerExists()) {
				log.warn("APP_BOOTSTRAP_ADMIN_EMAIL {} belongs to an account that is not an active IT Manager, and no "
						+ "active IT Manager exists. Nothing was changed; promote that account in the database or use "
						+ "another email.", email);
			}
			return;
		}
		// Only the first IT Manager comes from the environment: once one exists, accounts are managed in the app,
		// and a bootstrap account an IT Manager renamed or deleted must not come back at the next start.
		if (users.anyItManagerExists()) {
			log.warn("APP_BOOTSTRAP_ADMIN_EMAIL {} has no account, but an active IT Manager already exists, so none was "
					+ "created. IT Managers add accounts under Management > Users.", email);
			return;
		}
		if (password.length() < PasswordPolicy.MIN_LENGTH) {
			throw new IllegalStateException("APP_BOOTSTRAP_ADMIN_PASSWORD must be at least 8 characters.");
		}
		String name = bootstrap.adminName() == null || bootstrap.adminName().isBlank() ? "IT Manager"
				: bootstrap.adminName();
		try {
			create(name, email, password);
			log.info("Created the IT Manager account {}", email);
		}
		catch (ApiException ex) {
			// A Keycloak that is not up yet must not stop TaskFlow from starting; the next start retries.
			log.error("Could not create the IT Manager account {}: {}", email, ex.getMessage());
		}
	}

	/** An IT Manager from before Keycloak: the profile is here, but there is nothing to sign in with yet. */
	private boolean needsKeycloakAccount(User profile) {
		return profile.getKeycloakId() == null && profile.getRole() == Role.IT_MANAGER && profile.isActive();
	}

	/**
	 * Gives that profile the Keycloak account it is missing, so an installation that predates Keycloak can
	 * still be signed in to. The password from the environment is used only when Keycloak has no account for
	 * the address yet; an existing one keeps its own.
	 */
	private void adopt(User profile, String password) {
		String email = profile.getEmail();
		try {
			transaction.executeWithoutResult(status -> {
				String keycloakId = keycloak.findIdByEmail(email).orElseGet(() -> {
					if (password.length() < PasswordPolicy.MIN_LENGTH) {
						throw new IllegalStateException("APP_BOOTSTRAP_ADMIN_PASSWORD must be at least 8 characters.");
					}
					return accounts.createAccount(profile.getName(), email, password, Role.IT_MANAGER);
				});
				keycloak.assignRealmRole(keycloakId, Role.IT_MANAGER, null);
				users.linkToKeycloak(profile.getId(), keycloakId);
			});
			log.info("Linked the IT Manager account {} to Keycloak", email);
		}
		catch (ApiException ex) {
			log.error("Could not link the IT Manager account {} to Keycloak: {}", email, ex.getMessage());
		}
	}

	private void create(String name, String email, String password) {
		transaction.executeWithoutResult(status -> {
			Optional<String> existing = keycloak.findIdByEmail(email);
			if (existing.isPresent()) {
				log.info("Keycloak already has an account for {}; keeping its password and adding the TaskFlow "
						+ "profile.", email);
				keycloak.assignRealmRole(existing.get(), Role.IT_MANAGER, null);
				users.create(existing.get(), name, email, Role.IT_MANAGER, "IT Manager");
				return;
			}
			String keycloakId = accounts.createAccount(name, email, password, Role.IT_MANAGER);
			users.create(keycloakId, name, email, Role.IT_MANAGER, "IT Manager");
		});
	}

}
