package com.xdsdata.taskflow.common;

import java.util.Arrays;
import java.util.Optional;

/**
 * What a role lets someone do. Roles themselves are configuration (see {@link Roles}), but permissions are
 * code: every one of them is read somewhere in a guard, so the set only grows when behaviour does.
 * <p>
 * A role that holds none of these can still sign in, see the projects it belongs to and work on its own
 * tasks; that is the floor, not a permission.
 */
public enum Permission {

	/** See every project, task and person, whether or not a member: global search and the management views. */
	VIEW_ALL_WORK,

	/** Read the organisation-wide activity log. */
	VIEW_ACTIVITY_LOG,

	/** Add, edit, deactivate and delete accounts, and change what role they hold. */
	MANAGE_ACCOUNTS,

	/** Create projects, becoming their owner. */
	CREATE_PROJECTS;

	/** The authority Spring Security checks, e.g. {@code PERM_MANAGE_ACCOUNTS}. */
	public static final String AUTHORITY_PREFIX = "PERM_";

	public String authority() {
		return AUTHORITY_PREFIX + name();
	}

	/** Parses a name from configuration, ignoring case and surrounding space. */
	public static Optional<Permission> of(String name) {
		if (name == null) {
			return Optional.empty();
		}
		String wanted = name.trim();
		return Arrays.stream(values()).filter(p -> p.name().equalsIgnoreCase(wanted)).findFirst();
	}

}
