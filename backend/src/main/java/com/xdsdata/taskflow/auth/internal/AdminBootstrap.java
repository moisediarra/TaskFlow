package com.xdsdata.taskflow.auth.internal;

import java.util.Optional;

import com.xdsdata.taskflow.common.AppProperties;
import com.xdsdata.taskflow.common.Permission;
import com.xdsdata.taskflow.common.Role;
import com.xdsdata.taskflow.common.Roles;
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
 * Self-registration never grants the right to administer accounts, so the first account that can is created
 * from APP_BOOTSTRAP_ADMIN_EMAIL / APP_BOOTSTRAP_ADMIN_PASSWORD while no such account exists. It is created
 * in Keycloak and in TaskFlow together; if Keycloak already has one with that email, its existing password
 * is kept and only the TaskFlow profile is added.
 * <p>
 * Which role it gets is APP_BOOTSTRAP_ADMIN_ROLE, IT_MANAGER by default. Any configured role will do as long
 * as it grants {@link Permission#MANAGE_ACCOUNTS}, so an installation that renames or replaces the shipped
 * roles can still bootstrap itself.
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

	private final Roles roles;

	AdminBootstrap(UserService users, KeycloakAdminClient keycloak, KeycloakAccounts accounts,
			TransactionTemplate transaction, AppProperties properties, Roles roles) {
		this.users = users;
		this.keycloak = keycloak;
		this.accounts = accounts;
		this.transaction = transaction;
		this.properties = properties;
		this.roles = roles;
	}

	/** The role the bootstrap account gets; it has to be able to administer accounts, or it is pointless. */
	private Role bootstrapRole() {
		AppProperties.Bootstrap bootstrap = properties.bootstrap();
		String name = bootstrap == null || bootstrap.adminRole() == null || bootstrap.adminRole().isBlank()
				? Roles.IT_MANAGER : bootstrap.adminRole();
		Role role = roles.find(name)
			.orElseThrow(() -> new IllegalStateException("APP_BOOTSTRAP_ADMIN_ROLE is '" + name
					+ "', which is not a configured role. Choose one of: "
					+ roles.all().stream().map(Role::name).toList()));
		if (!role.can(Permission.MANAGE_ACCOUNTS)) {
			throw new IllegalStateException("APP_BOOTSTRAP_ADMIN_ROLE is '" + role.name() + "', which does not grant "
					+ Permission.MANAGE_ACCOUNTS + ", so the account it creates could not administer accounts. "
					+ "Choose one of: " + roles.namesWith(Permission.MANAGE_ACCOUNTS));
		}
		return role;
	}

	@Override
	public void run(ApplicationArguments args) {
		AppProperties.Bootstrap bootstrap = properties.bootstrap();
		String email = bootstrap == null ? null : bootstrap.adminEmail();
		String password = bootstrap == null ? null : bootstrap.adminPassword();
		if (email == null || email.isBlank() || password == null || password.isBlank()) {
			if (!users.anyAccountAdminExists()) {
				log.warn("No account can administer accounts. Set APP_BOOTSTRAP_ADMIN_EMAIL and "
						+ "APP_BOOTSTRAP_ADMIN_PASSWORD to create one.");
			}
			return;
		}
		Role role = bootstrapRole();
		Optional<User> profile = users.findByEmail(email);
		if (profile.isPresent()) {
			if (needsKeycloakAccount(profile.get())) {
				adopt(profile.get(), password);
			}
			else if (!users.anyAccountAdminExists()) {
				log.warn("APP_BOOTSTRAP_ADMIN_EMAIL {} belongs to an account that cannot administer accounts, and no "
						+ "account can. Nothing was changed; give that account a role with {} in the database, or use "
						+ "another email.", email, Permission.MANAGE_ACCOUNTS);
			}
			return;
		}
		// Only the first one comes from the environment: once it exists, accounts are managed in the app, and a
		// bootstrap account an IT Manager renamed or deleted must not come back at the next start.
		if (users.anyAccountAdminExists()) {
			log.warn("APP_BOOTSTRAP_ADMIN_EMAIL {} has no account, but another account can already administer "
					+ "accounts, so none was created. Accounts are added under Management > Users.", email);
			return;
		}
		if (password.length() < PasswordPolicy.MIN_LENGTH) {
			throw new IllegalStateException("APP_BOOTSTRAP_ADMIN_PASSWORD must be at least 8 characters.");
		}
		String name = bootstrap.adminName() == null || bootstrap.adminName().isBlank() ? role.label()
				: bootstrap.adminName();
		try {
			create(name, email, password, role);
			log.info("Created the {} account {}", role.name(), email);
		}
		catch (ApiException ex) {
			// A Keycloak that is not up yet must not stop TaskFlow from starting; the next start retries.
			log.error("Could not create the {} account {}: {}", role.name(), email, ex.getMessage());
		}
	}

	/** An administrator from before Keycloak: the profile is here, but there is nothing to sign in with yet. */
	private boolean needsKeycloakAccount(User profile) {
		return profile.getKeycloakId() == null && profile.isActive()
				&& roles.byName(profile.getRole()).can(Permission.MANAGE_ACCOUNTS);
	}

	/**
	 * Gives that profile the Keycloak account it is missing, so an installation that predates Keycloak can
	 * still be signed in to. The password from the environment is used only when Keycloak has no account for
	 * the address yet; an existing one keeps its own.
	 */
	private void adopt(User profile, String password) {
		String email = profile.getEmail();
		String role = profile.getRole();
		try {
			transaction.executeWithoutResult(status -> {
				String keycloakId = keycloak.findIdByEmail(email).orElseGet(() -> {
					if (password.length() < PasswordPolicy.MIN_LENGTH) {
						throw new IllegalStateException("APP_BOOTSTRAP_ADMIN_PASSWORD must be at least 8 characters.");
					}
					return accounts.createAccount(profile.getName(), email, password, role);
				});
				keycloak.assignRealmRole(keycloakId, role, null);
				users.linkToKeycloak(profile.getId(), keycloakId);
			});
			log.info("Linked the {} account {} to Keycloak", role, email);
		}
		catch (ApiException ex) {
			log.error("Could not link the {} account {} to Keycloak: {}", role, email, ex.getMessage());
		}
	}

	private void create(String name, String email, String password, Role role) {
		transaction.executeWithoutResult(status -> {
			Optional<String> existing = keycloak.findIdByEmail(email);
			if (existing.isPresent()) {
				log.info("Keycloak already has an account for {}; keeping its password and adding the TaskFlow "
						+ "profile.", email);
				keycloak.assignRealmRole(existing.get(), role.name(), null);
				users.create(existing.get(), name, email, role.name(), role.label());
				return;
			}
			String keycloakId = accounts.createAccount(name, email, password, role.name());
			users.create(keycloakId, name, email, role.name(), role.label());
		});
	}

}
