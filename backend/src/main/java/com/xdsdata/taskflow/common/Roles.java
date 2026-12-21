package com.xdsdata.taskflow.common;

import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * The roles this installation has, read from {@code app.roles} at startup (claude.md §3).
 * <p>
 * Adding a role means adding an entry there and a realm role of the same name in Keycloak: no code change.
 * Keycloak decides which role an account holds; this catalog decides what that role may do.
 */
@Component
public class Roles {

	/** The roles TaskFlow ships with. They are ordinary configuration entries and may be edited or removed. */
	public static final String IT_MANAGER = "IT_MANAGER";

	public static final String PROJECT_OWNER = "PROJECT_OWNER";

	public static final String MEMBER = "MEMBER";

	/** A name that can be a Keycloak realm role and a Spring Security authority without quoting. */
	private static final Pattern VALID_NAME = Pattern.compile("[A-Z][A-Z0-9_]{0,38}");

	private static final Logger log = LoggerFactory.getLogger(Roles.class);

	private final Map<String, Role> byName;

	private final List<Role> ordered;

	private final Role defaultRole;

	@Autowired
	public Roles(AppProperties properties) {
		this(properties.roles(), properties.defaultRole());
	}

	/** Builds a catalog straight from a configuration map, which is what the tests use. */
	public Roles(Map<String, AppProperties.RoleDefinition> configured, String defaultRole) {
		this.byName = build(configured);
		this.ordered = byName.values()
			.stream()
			.sorted(Comparator.comparingInt(Role::rank).reversed().thenComparing(Role::name))
			.toList();
		this.defaultRole = resolveDefault(defaultRole);
		log.info("Roles configured: {}", ordered.stream().map(Roles::describe).toList());
	}

	/** Every configured role, most privileged first. */
	public List<Role> all() {
		return ordered;
	}

	/** The role an account gets when the realm grants it none of these, which is what self-registration does. */
	public Role defaultRole() {
		return defaultRole;
	}

	public Optional<Role> find(String name) {
		return name == null ? Optional.empty() : Optional.ofNullable(byName.get(name.trim().toUpperCase()));
	}

	/**
	 * The role of that name, or a permission-less stand-in when configuration no longer describes it, so a
	 * role removed from the catalog cannot break the accounts that still hold it.
	 */
	public Role byName(String name) {
		return find(name).orElseGet(() -> {
			log.warn("Account role {} is not configured; treating it as having no permissions", name);
			return Role.unknown(name);
		});
	}

	/** Names of the roles carrying this permission; used to find, say, everyone who can manage accounts. */
	public List<String> namesWith(Permission permission) {
		return ordered.stream().filter(role -> role.can(permission)).map(Role::name).toList();
	}

	/** The most privileged of these names that is configured, for a token that carries several. */
	public Optional<Role> mostPrivileged(Iterable<String> names) {
		Role best = null;
		for (String name : names) {
			Role candidate = find(name).orElse(null);
			if (candidate != null && (best == null || candidate.rank() > best.rank())) {
				best = candidate;
			}
		}
		return Optional.ofNullable(best);
	}

	private static Map<String, Role> build(Map<String, AppProperties.RoleDefinition> configured) {
		if (configured == null || configured.isEmpty()) {
			throw new IllegalStateException("No roles configured. Set app.roles (see application.yml).");
		}
		Map<String, Role> roles = new LinkedHashMap<>();
		configured.forEach((rawName, definition) -> {
			String name = rawName == null ? "" : rawName.trim().toUpperCase();
			if (!VALID_NAME.matcher(name).matches()) {
				throw new IllegalStateException("Role name '" + rawName
						+ "' is not usable: use capitals, digits and underscores, starting with a letter, "
						+ "e.g. TEAM_LEAD. It also becomes the Keycloak realm role.");
			}
			roles.put(name, new Role(name, definition.label(), definition.description(),
					definition.rank() == null ? 0 : definition.rank(), permissionsOf(name, definition)));
		});
		if (roles.values().stream().noneMatch(role -> role.can(Permission.MANAGE_ACCOUNTS))) {
			throw new IllegalStateException("No role grants " + Permission.MANAGE_ACCOUNTS
					+ ", so nobody could administer accounts. Give it to at least one role in app.roles.");
		}
		return Map.copyOf(roles);
	}

	private static Set<Permission> permissionsOf(String role, AppProperties.RoleDefinition definition) {
		List<String> names = definition.permissions() == null ? List.of() : definition.permissions();
		Set<Permission> permissions = EnumSet.noneOf(Permission.class);
		for (String name : names) {
			permissions.add(Permission.of(name)
				.orElseThrow(() -> new IllegalStateException("Role " + role + " lists unknown permission '" + name
						+ "'. The permissions are: " + List.of(Permission.values()))));
		}
		return permissions;
	}

	private Role resolveDefault(String name) {
		if (name == null || name.isBlank()) {
			throw new IllegalStateException("APP_DEFAULT_ROLE must be set to one of: " + byName.keySet());
		}
		Role role = find(name).orElseThrow(() -> new IllegalStateException(
				"APP_DEFAULT_ROLE is '" + name + "', which is not a configured role. Choose one of: " + byName.keySet()));
		if (role.can(Permission.MANAGE_ACCOUNTS)) {
			// Anyone who registered themselves would otherwise be able to administer every account.
			throw new IllegalStateException("APP_DEFAULT_ROLE cannot be " + role.name() + ", because it grants "
					+ Permission.MANAGE_ACCOUNTS + " and people who register themselves receive it.");
		}
		return role;
	}

	private static String describe(Role role) {
		return role.name() + role.permissions();
	}

}
