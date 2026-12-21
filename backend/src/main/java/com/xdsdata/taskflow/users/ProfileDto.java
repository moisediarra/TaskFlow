package com.xdsdata.taskflow.users;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import com.xdsdata.taskflow.common.Permission;
import com.xdsdata.taskflow.common.Role;
import com.xdsdata.taskflow.common.Roles;

/**
 * The signed-in user's own profile. Credentials live in Keycloak and never appear here.
 *
 * @param role the role's name, as the Keycloak realm spells it
 * @param roleLabel the same role as it is shown to people
 * @param permissions what that role allows, so the app can hide what this user cannot do; the backend
 * checks them again on every request (claude.md §32)
 */
public record ProfileDto(UUID id, String name, String email, String role, String roleLabel,
		Set<Permission> permissions, UserStatus status, String jobTitle, String avatar, Instant createdAt) {

	public static ProfileDto from(User user, Roles roles) {
		Role role = roles.byName(user.getRole());
		return new ProfileDto(user.getId(), user.getName(), user.getEmail(), role.name(), role.label(),
				role.permissions(), user.getStatus(), user.getJobTitle(), user.getAvatar(), user.getCreatedAt());
	}

}
