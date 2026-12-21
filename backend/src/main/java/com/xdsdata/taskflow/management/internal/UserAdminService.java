package com.xdsdata.taskflow.management.internal;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.xdsdata.taskflow.activity.ActivityAction;
import com.xdsdata.taskflow.activity.ActivityService;
import com.xdsdata.taskflow.auth.AccountSecurity;
import com.xdsdata.taskflow.common.AuthUser;
import com.xdsdata.taskflow.common.Permission;
import com.xdsdata.taskflow.common.Role;
import com.xdsdata.taskflow.common.Roles;
import com.xdsdata.taskflow.common.error.BadRequestException;
import com.xdsdata.taskflow.common.error.ConflictException;
import com.xdsdata.taskflow.management.internal.ManagementDtos.UserRowDto;
import com.xdsdata.taskflow.management.internal.UserAdminRequests.CreateUserRequest;
import com.xdsdata.taskflow.management.internal.UserAdminRequests.UpdateUserRequest;
import com.xdsdata.taskflow.projects.ProjectService;
import com.xdsdata.taskflow.users.User;
import com.xdsdata.taskflow.users.UserService;
import com.xdsdata.taskflow.users.UserStatus;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The IT Manager's account administration (claude.md §31): create accounts, correct their details, reset
 * passwords, change roles, deactivate, reactivate and delete. Every change needs explicit authorization (the
 * IT Manager re-enters their own password, which Keycloak checks) and is recorded in the activity log;
 * passwords never are. Each change is made in Keycloak and in TaskFlow together.
 * <ul>
 * <li>IT Managers can edit their own details here, but not their own role, status or password, and they
 * can't delete themselves.</li>
 * <li>TaskFlow always keeps at least one active IT Manager.</li>
 * <li>A new role or sign-in email, a password reset, deactivation and deletion all sign the person out
 * everywhere at once: their next access token has to be a new one, carrying the change.</li>
 * <li>Deleting removes the account but keeps the person's work: their tasks stay (unassigned) and the
 * activity history keeps their name. People who own projects can't be deleted; deactivate them instead.</li>
 * </ul>
 */
@Service
class UserAdminService {

	private final UserService users;

	private final AccountSecurity accountSecurity;

	private final ActivityService activity;

	private final ManagementService management;

	private final ProjectService projects;

	private final Roles roles;

	UserAdminService(UserService users, AccountSecurity accountSecurity, ActivityService activity,
			ManagementService management, ProjectService projects, Roles roles) {
		this.users = users;
		this.accountSecurity = accountSecurity;
		this.activity = activity;
		this.management = management;
		this.projects = projects;
		this.roles = roles;
	}

	/** Rejects a role the installation does not have, so a typo is a 400 and never a half-made account. */
	private Role require(String name) {
		return roles.find(name)
			.orElseThrow(() -> new BadRequestException("UNKNOWN_ROLE",
					"\"" + name + "\" is not a role here.",
					Map.of("role", "Choose one of: " + roles.all().stream().map(Role::label).toList() + ".")));
	}

	@Transactional
	UserRowDto create(AuthUser actor, CreateUserRequest request) {
		accountSecurity.verifyPassword(actor.id(), request.currentPassword());
		Role role = require(request.role());
		User user = accountSecurity.createAccount(request.name(), request.email(), request.password(),
				request.confirmPassword(), role.name(), request.jobTitle());
		Map<String, Object> metadata = about(user);
		metadata.put("role", role.name());
		activity.record(actor, ActivityAction.USER_CREATED, null, null,
				"%s created an account for %s (%s).".formatted(actor.name(), user.getName(), role.label()), metadata);
		return management.row(user);
	}

	@Transactional
	UserRowDto updateDetails(AuthUser actor, UUID userId, UpdateUserRequest request) {
		User target = users.getById(userId);
		accountSecurity.verifyPassword(actor.id(), request.currentPassword());
		String previousName = target.getName();
		String previousEmail = target.getEmail();
		String previousJobTitle = target.getJobTitle();
		User updated = accountSecurity.updateAccountDetails(userId, request.name(), request.email(),
				request.jobTitle());

		List<String> changed = new ArrayList<>();
		Map<String, Object> metadata = about(updated);
		if (!previousName.equals(updated.getName())) {
			changed.add("name");
			metadata.put("previousName", previousName);
		}
		if (!previousEmail.equals(updated.getEmail())) {
			changed.add("email");
			metadata.put("previousEmail", previousEmail);
			metadata.put("newEmail", updated.getEmail());
			// The email is the sign-in name and is carried in every access token, so the ones already issued
			// (and any reset link sent to the old, perhaps mistyped, address) must stop working.
			accountSecurity.revokeAllSessions(userId);
		}
		if (!Objects.equals(previousJobTitle, updated.getJobTitle())) {
			changed.add("job title");
		}
		if (!changed.isEmpty()) {
			metadata.put("changedFields", changed);
			activity.record(actor, ActivityAction.USER_UPDATED, null, null,
					"%s updated %s's account (%s).".formatted(actor.name(), previousName, String.join(", ", changed)),
					metadata);
		}
		return management.row(updated);
	}

	@Transactional
	UserRowDto changeRole(AuthUser actor, UUID userId, String roleName, String currentPassword) {
		Role role = require(roleName);
		User target = authorize(actor, userId, currentPassword, "You can't change your own role.");
		Role previous = roles.byName(target.getRole());
		if (!previous.name().equals(role.name())) {
			if (previous.can(Permission.MANAGE_ACCOUNTS) && !role.can(Permission.MANAGE_ACCOUNTS)
					&& target.isActive()) {
				requireAnotherAccountAdmin();
			}
			accountSecurity.changeAccountRole(userId, role.name());
			// The role travels in the access token, so the new one only applies once a new token is issued.
			accountSecurity.revokeAllSessions(userId);
			Map<String, Object> metadata = about(target);
			metadata.put("oldRole", previous.name());
			metadata.put("newRole", role.name());
			activity.record(actor, ActivityAction.USER_ROLE_CHANGED, null, null,
					"%s changed %s's role from %s to %s.".formatted(actor.name(), target.getName(), previous.label(),
							role.label()),
					metadata);
		}
		return management.row(users.getById(userId));
	}

	@Transactional
	UserRowDto changeStatus(AuthUser actor, UUID userId, UserStatus status, String currentPassword) {
		User target = authorize(actor, userId, currentPassword, "You can't change your own account status.");
		UserStatus previous = target.getStatus();
		if (previous != status) {
			if (status == UserStatus.DEACTIVATED && canManageAccounts(target)) {
				requireAnotherAccountAdmin();
			}
			accountSecurity.changeAccountStatus(userId, status);
			if (status == UserStatus.DEACTIVATED) {
				accountSecurity.revokeAllSessions(userId);
			}
			Map<String, Object> metadata = about(target);
			metadata.put("oldAccountStatus", previous.name());
			metadata.put("newAccountStatus", status.name());
			String verb = status == UserStatus.DEACTIVATED ? "deactivated" : "reactivated";
			activity.record(actor, ActivityAction.USER_STATUS_CHANGED, null, null,
					"%s %s %s's account.".formatted(actor.name(), verb, target.getName()), metadata);
		}
		return management.row(users.getById(userId));
	}

	/** Sets a new password the IT Manager shares with the person, who is signed out everywhere at once. */
	@Transactional
	void resetPassword(AuthUser actor, UUID userId, String newPassword, String confirmation, String currentPassword) {
		User target = authorize(actor, userId, currentPassword, "To change your own password, use your profile.");
		accountSecurity.setPassword(userId, newPassword, confirmation);
		activity.record(actor, ActivityAction.USER_PASSWORD_RESET, null, null,
				"%s reset %s's password.".formatted(actor.name(), target.getName()), about(target));
	}

	@Transactional
	void delete(AuthUser actor, UUID userId, String currentPassword) {
		requireNotSelf(actor, userId, "You can't delete your own account.");
		// Locked first, so nothing can start referencing the account (a new project, a membership) until it is
		// gone: the ownership check below stays true.
		User target = users.lockForUpdate(userId);
		accountSecurity.verifyPassword(actor.id(), currentPassword);
		long owned = management.ownedProjectCount(userId);
		if (owned > 0) {
			throw new ConflictException("OWNS_PROJECTS",
					"%s owns %d %s, so the account can't be deleted. Deactivate it instead.".formatted(target.getName(),
							owned, owned == 1 ? "project" : "projects"));
		}
		if (canManageAccounts(target) && target.isActive()) {
			requireAnotherAccountAdmin();
		}
		Map<String, Object> metadata = about(target);
		metadata.put("role", target.getRole());
		String name = target.getName();
		// Signed out and treated as inactive first: no notifications are created for, or pushed to, a person
		// whose account is about to disappear.
		accountSecurity.changeAccountStatus(userId, UserStatus.DEACTIVATED);
		accountSecurity.revokeAllSessions(userId);
		projects.removeFromAllProjects(actor, userId);
		activity.record(actor, ActivityAction.USER_DELETED, null, null,
				"%s deleted %s's account.".formatted(actor.name(), name), metadata);
		// The Keycloak account goes once this transaction has committed; the TaskFlow row goes with it.
		accountSecurity.deleteAccount(userId);
		users.delete(userId);
	}

	private User authorize(AuthUser actor, UUID userId, String currentPassword, String selfMessage) {
		requireNotSelf(actor, userId, selfMessage);
		User target = users.getById(userId);
		accountSecurity.verifyPassword(actor.id(), currentPassword);
		return target;
	}

	private static void requireNotSelf(AuthUser actor, UUID userId, String message) {
		if (actor.id().equals(userId)) {
			throw new BadRequestException("CANNOT_CHANGE_SELF", message);
		}
	}

	private boolean canManageAccounts(User user) {
		return roles.byName(user.getRole()).can(Permission.MANAGE_ACCOUNTS);
	}

	/**
	 * Keeps at least one active account able to administer accounts, whatever the roles are called, so that
	 * no change here can lock everybody out of account administration.
	 */
	private void requireAnotherAccountAdmin() {
		if (users.lockActiveAccountAdmins().size() <= 1) {
			throw new ConflictException("LAST_ACCOUNT_ADMIN",
					"TaskFlow needs at least one active account that can manage accounts.");
		}
	}

	/** Who the change was about; the snapshot keeps the log readable after renames and deletions. */
	private static Map<String, Object> about(User user) {
		Map<String, Object> metadata = new LinkedHashMap<>();
		metadata.put("targetUserId", user.getId().toString());
		metadata.put("targetUserName", user.getName());
		return metadata;
	}

}
