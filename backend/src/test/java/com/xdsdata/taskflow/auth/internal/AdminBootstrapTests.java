package com.xdsdata.taskflow.auth.internal;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.xdsdata.taskflow.common.AppProperties;
import com.xdsdata.taskflow.common.Roles;
import com.xdsdata.taskflow.support.TestRoles;
import com.xdsdata.taskflow.users.User;
import com.xdsdata.taskflow.users.UserService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The environment only creates the first IT Manager; afterwards accounts are managed in the app. */
@ExtendWith(MockitoExtension.class)
class AdminBootstrapTests {

	private static final String EMAIL = "first.admin@taskflow.local";

	private static final String KEYCLOAK_ID = "7f0e1a3c-0000-4000-8000-000000000001";

	@Mock
	private UserService users;

	@Mock
	private KeycloakAdminClient keycloak;

	@Mock
	private KeycloakAccounts accounts;

	@Mock
	private AppProperties properties;

	@Test
	void createsTheFirstAccountAdministratorInKeycloakAndInTaskFlow() {
		configure("Long-enough-1");
		when(users.findByEmail(EMAIL)).thenReturn(Optional.empty());
		when(users.anyAccountAdminExists()).thenReturn(false);
		when(keycloak.findIdByEmail(EMAIL)).thenReturn(Optional.empty());
		when(accounts.createAccount("IT Manager", EMAIL, "Long-enough-1", Roles.IT_MANAGER)).thenReturn(KEYCLOAK_ID);

		bootstrap().run(null);

		verify(users).create(KEYCLOAK_ID, "IT Manager", EMAIL, Roles.IT_MANAGER, "IT Manager");
	}

	/** A Keycloak account that is already there keeps its password; only the profile is missing. */
	@Test
	void adoptsAKeycloakAccountThatAlreadyExists() {
		configure("Long-enough-1");
		when(users.findByEmail(EMAIL)).thenReturn(Optional.empty());
		when(users.anyAccountAdminExists()).thenReturn(false);
		when(keycloak.findIdByEmail(EMAIL)).thenReturn(Optional.of(KEYCLOAK_ID));

		bootstrap().run(null);

		verify(keycloak).assignRealmRole(KEYCLOAK_ID, Roles.IT_MANAGER, null);
		verify(users).create(KEYCLOAK_ID, "IT Manager", EMAIL, Roles.IT_MANAGER, "IT Manager");
		verify(accounts, never()).createAccount(any(), any(), any(), any());
	}

	@Test
	void doesNotRecreateABootstrapAccountThatWasRenamedOrDeleted() {
		configure("Long-enough-1");
		when(users.findByEmail(EMAIL)).thenReturn(Optional.empty());
		when(users.anyAccountAdminExists()).thenReturn(true);

		bootstrap().run(null);

		verify(users, never()).create(any(), any(), any(), any(), any());
	}

	@Test
	void leavesAnExistingAccountAlone() {
		configure("Long-enough-1");
		when(users.findByEmail(EMAIL)).thenReturn(Optional.of(mock(User.class)));

		bootstrap().run(null);

		verify(users, never()).create(any(), any(), any(), any(), any());
	}

	@Test
	void refusesAShortPassword() {
		configure("short");
		when(users.findByEmail(EMAIL)).thenReturn(Optional.empty());
		when(users.anyAccountAdminExists()).thenReturn(false);

		assertThatThrownBy(() -> bootstrap().run(null)).isInstanceOf(IllegalStateException.class);
		verify(users, never()).create(any(), anyString(), eq(EMAIL), any(), any());
	}

	/** The role an added role could replace: the bootstrap account only has to be able to manage accounts. */
	@Test
	void createsTheFirstAccountWithTheConfiguredRole() {
		when(properties.bootstrap())
			.thenReturn(new AppProperties.Bootstrap(EMAIL, "Long-enough-1", null, "SUPERUSER"));
		when(users.findByEmail(EMAIL)).thenReturn(Optional.empty());
		when(users.anyAccountAdminExists()).thenReturn(false);
		when(keycloak.findIdByEmail(EMAIL)).thenReturn(Optional.empty());
		when(accounts.createAccount("Superuser", EMAIL, "Long-enough-1", "SUPERUSER")).thenReturn(KEYCLOAK_ID);

		bootstrap(withSuperuser()).run(null);

		verify(users).create(KEYCLOAK_ID, "Superuser", EMAIL, "SUPERUSER", "Superuser");
	}

	/** A bootstrap role that cannot manage accounts would leave nobody able to, so it is refused. */
	@Test
	void refusesABootstrapRoleThatCannotManageAccounts() {
		when(properties.bootstrap()).thenReturn(new AppProperties.Bootstrap(EMAIL, "Long-enough-1", null, Roles.MEMBER));

		// The role is checked before anything is read or written, so nothing else is stubbed here.
		assertThatThrownBy(() -> bootstrap().run(null)).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("MANAGE_ACCOUNTS");
	}

	private void configure(String password) {
		when(properties.bootstrap()).thenReturn(new AppProperties.Bootstrap(EMAIL, password, null, Roles.IT_MANAGER));
	}

	/** A catalog whose account administrator is called something else entirely. */
	private static Roles withSuperuser() {
		return new Roles(Map.of("SUPERUSER",
				new AppProperties.RoleDefinition("Superuser", "Runs the place.", 50,
						List.of("VIEW_ALL_WORK", "MANAGE_ACCOUNTS")),
				Roles.MEMBER, new AppProperties.RoleDefinition("Member", "", 10, List.of())), Roles.MEMBER);
	}

	private AdminBootstrap bootstrap() {
		return bootstrap(TestRoles.catalog());
	}

	private AdminBootstrap bootstrap(Roles roles) {
		TransactionTemplate transaction = mock(TransactionTemplate.class);
		org.mockito.Mockito.lenient().doAnswer(invocation -> {
			invocation.<java.util.function.Consumer<org.springframework.transaction.TransactionStatus>>getArgument(0)
				.accept(new SimpleTransactionStatus());
			return null;
		}).when(transaction).executeWithoutResult(any());
		return new AdminBootstrap(users, keycloak, accounts, transaction, properties, roles);
	}

}
