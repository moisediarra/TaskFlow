package com.xdsdata.taskflow.common;

import java.util.EnumSet;
import java.util.Set;

/**
 * A global role: a name the realm grants, and the permissions it carries (claude.md §3).
 * <p>
 * Roles are configuration, not code. The three TaskFlow ships with are defined in application.yml like any
 * other, and more can be added there without touching this class; see {@link Roles}. Nothing branches on a
 * role's <em>name</em> — guards ask {@link #can(Permission)} — so a new role behaves exactly as its
 * permissions say.
 *
 * @param name identifier, matching the Keycloak realm role, e.g. {@code IT_MANAGER}
 * @param label how the role is shown to people, e.g. "IT Manager"
 * @param description one line explaining the role, shown where an account's role is chosen
 * @param rank which role wins when an account holds several; higher is more privileged
 * @param permissions what the role may do
 */
public record Role(String name, String label, String description, int rank, Set<Permission> permissions) {

	/** The authority prefix Spring Security expects for {@code hasRole(...)}. */
	public static final String AUTHORITY_PREFIX = "ROLE_";

	public Role {
		if (name == null || name.isBlank()) {
			throw new IllegalArgumentException("A role needs a name");
		}
		name = name.trim();
		label = label == null || label.isBlank() ? name : label.trim();
		description = description == null ? "" : description.trim();
		permissions = permissions == null || permissions.isEmpty() ? Set.of() : EnumSet.copyOf(permissions);
	}

	/**
	 * A role an account holds that configuration no longer describes, so that removing a role from the
	 * catalog locks those accounts out of privileged work instead of breaking every request they make.
	 */
	public static Role unknown(String name) {
		return new Role(name, name, "This role is no longer configured.", Integer.MIN_VALUE, Set.of());
	}

	public boolean can(Permission permission) {
		return permissions.contains(permission);
	}

	public String authority() {
		return AUTHORITY_PREFIX + name;
	}

}
