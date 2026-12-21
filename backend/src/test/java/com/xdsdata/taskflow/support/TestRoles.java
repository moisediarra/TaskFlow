package com.xdsdata.taskflow.support;

import java.util.List;
import java.util.Map;

import com.xdsdata.taskflow.common.AppProperties.RoleDefinition;
import com.xdsdata.taskflow.common.Permission;
import com.xdsdata.taskflow.common.Role;
import com.xdsdata.taskflow.common.Roles;

/**
 * The three roles application.yml ships with, for unit tests that need a {@link Role} without a Spring
 * context. Integration tests get the real catalog from configuration instead.
 */
public final class TestRoles {

	public static final Map<String, RoleDefinition> SHIPPED = Map.of(Roles.IT_MANAGER,
			new RoleDefinition("IT Manager", "Sees every project and person, and manages accounts.", 30,
					List.of("VIEW_ALL_WORK", "VIEW_ACTIVITY_LOG", "MANAGE_ACCOUNTS", "CREATE_PROJECTS")),
			Roles.PROJECT_OWNER,
			new RoleDefinition("Project Owner", "Creates projects and manages their members and tasks.", 20,
					List.of("CREATE_PROJECTS")),
			Roles.MEMBER,
			new RoleDefinition("Member", "Takes part in the projects they belong to.", 10, List.of()));

	/** A catalog of the shipped roles, defaulting new accounts to PROJECT_OWNER as application.yml does. */
	public static Roles catalog() {
		return new Roles(SHIPPED, Roles.PROJECT_OWNER);
	}

	public static Role itManager() {
		return catalog().byName(Roles.IT_MANAGER);
	}

	public static Role projectOwner() {
		return catalog().byName(Roles.PROJECT_OWNER);
	}

	public static Role member() {
		return catalog().byName(Roles.MEMBER);
	}

	/** A role carrying exactly these permissions, for checking a guard rather than a particular role. */
	public static Role with(Permission... permissions) {
		return new Role("CUSTOM", "Custom", "", 15, java.util.Set.of(permissions));
	}

	private TestRoles() {
	}

}
