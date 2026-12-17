package com.xdsdata.taskflow;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

import com.xdsdata.taskflow.common.AppProperties;
import com.xdsdata.taskflow.support.KeycloakTestAdmin;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;

/**
 * The services TaskFlow runs against: PostgreSQL, and a Keycloak with the real realm file imported, so the
 * tests exercise sign-in, role mapping and account administration against the identity provider itself
 * rather than a stand-in.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

	/** The realm is imported from the same file the Docker stack uses. */
	private static final Path REALM_FILE = Path.of("..", "docker", "keycloak", "taskflow-realm.json");

	public static final String ADMIN_CLIENT_SECRET = "test-admin-client-secret";

	public static final String CONFIRM_CLIENT_SECRET = "test-confirm-client-secret";

	private static final int KEYCLOAK_PORT = 8080;

	@Bean
	@ServiceConnection
	PostgreSQLContainer postgresContainer() {
		return new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));
	}

	@Bean
	GenericContainer<?> keycloakContainer() {
		Path realm = REALM_FILE.toAbsolutePath().normalize();
		if (!Files.isRegularFile(realm)) {
			throw new IllegalStateException("The TaskFlow realm file is missing: " + realm);
		}
		return new GenericContainer<>(DockerImageName.parse("quay.io/keycloak/keycloak:26.8.3"))
			.withCommand("start-dev", "--import-realm")
			.withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", "admin")
			.withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", "admin")
			// The same sub-path as the Docker stack, so the two differ in as little as possible.
			.withEnv("KC_HTTP_RELATIVE_PATH", "/auth")
			.withEnv("TASKFLOW_PUBLIC_URL", "http://localhost")
			.withEnv("TASKFLOW_ADMIN_CLIENT_SECRET", ADMIN_CLIENT_SECRET)
			.withEnv("TASKFLOW_CONFIRM_CLIENT_SECRET", CONFIRM_CLIENT_SECRET)
			.withCopyFileToContainer(MountableFile.forHostPath(realm),
					"/opt/keycloak/data/import/taskflow-realm.json")
			.withExposedPorts(KEYCLOAK_PORT)
			.waitingFor(Wait.forHttp("/auth/realms/taskflow/.well-known/openid-configuration")
				.forPort(KEYCLOAK_PORT)
				.forStatusCode(200))
			.withStartupTimeout(Duration.ofMinutes(3));
	}

	/**
	 * Keycloak is reached on its mapped port, which is also the host the browser would use, so the issuer
	 * in the tokens it mints is the one the application is told to expect.
	 */
	@Bean
	KeycloakTestAdmin keycloakTestAdmin(AppProperties properties) {
		return new KeycloakTestAdmin(properties.keycloak());
	}

	@Bean
	DynamicPropertyRegistrar keycloakProperties(GenericContainer<?> keycloakContainer) {
		return registry -> {
			String baseUrl = "http://" + keycloakContainer.getHost() + ":"
					+ keycloakContainer.getMappedPort(KEYCLOAK_PORT) + "/auth";
			registry.add("app.keycloak.issuer-uri", () -> baseUrl + "/realms/taskflow");
			registry.add("app.keycloak.internal-url", () -> baseUrl);
			registry.add("app.keycloak.admin-client-secret", () -> ADMIN_CLIENT_SECRET);
			registry.add("app.keycloak.confirm-client-secret", () -> CONFIRM_CLIENT_SECRET);
		};
	}

}
