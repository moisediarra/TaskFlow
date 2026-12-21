package com.xdsdata.taskflow.common;

import java.util.UUID;

/**
 * The authenticated user making a request; also used as the actor recorded on domain events.
 * Reloaded from the database on every request, so role changes and deactivation apply immediately.
 */
public record AuthUser(UUID id, String name, String email, Role role) {

	/**
	 * Whether this user's role carries the permission. Guards ask this rather than comparing role names, so
	 * a role added to {@code app.roles} works everywhere without a code change.
	 */
	public boolean can(Permission permission) {
		return role != null && role.can(permission);
	}

	public boolean canSeeAllWork() {
		return can(Permission.VIEW_ALL_WORK);
	}

	public boolean canCreateProjects() {
		return can(Permission.CREATE_PROJECTS);
	}

}
