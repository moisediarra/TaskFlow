package com.xdsdata.taskflow.support;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.xdsdata.taskflow.TestcontainersConfiguration;
import com.xdsdata.taskflow.auth.AccountSecurity;
import com.xdsdata.taskflow.common.Roles;
import com.xdsdata.taskflow.users.UserService;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.ObjectMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Base class for API integration tests: the whole application against PostgreSQL 18 and Keycloak in
 * Testcontainers, driven through MockMvc. All tests share one application context, database and realm, so
 * every test creates its own users (unique emails) and never depends on global counts.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
public abstract class IntegrationTest {

	protected static final String PASSWORD = "Sup3r-secret!";

	@Autowired
	protected MockMvc mvc;

	@Autowired
	protected ObjectMapper json;

	@Autowired
	protected UserService users;

	@Autowired
	protected AccountSecurity accounts;

	@Autowired
	protected KeycloakTestAdmin keycloak;

	// ---- users and sessions ----

	protected static String uniqueEmail(String name) {
		return name.toLowerCase().replace(' ', '.') + "." + UUID.randomUUID().toString().substring(0, 8) + "@test.local";
	}

	/** Signs up through Keycloak, which grants no TaskFlow role, and signs in; the default role applies. */
	protected Session register(String name) throws Exception {
		String email = uniqueEmail(name);
		keycloak.createSelfRegisteredAccount(name, email, PASSWORD);
		return login(email, PASSWORD);
	}

	/** Creates an account with a given global role the way an IT Manager does, and signs in. */
	protected Session createUser(String name, String role) throws Exception {
		String email = uniqueEmail(name);
		accounts.createAccount(name, email, PASSWORD, PASSWORD, role, null);
		return login(email, PASSWORD);
	}

	/**
	 * Obtains an access token from Keycloak, then calls the API once: the TaskFlow profile of a realm
	 * account is created, or claimed, on its first authenticated request.
	 */
	protected Session login(String email, String password) throws Exception {
		MvcResult result = signIn(email, password);
		if (result.getResponse().getStatus() == HttpStatus.UNAUTHORIZED.value()) {
			// Signing out everywhere refuses every token issued up to the end of that second, and a test gets
			// that far inside one. A person never would, so waiting it out keeps the test honest.
			Thread.sleep(1100);
			result = signIn(email, password);
		}
		assertThat(result.getResponse().getStatus()).isEqualTo(HttpStatus.OK.value());
		return new Session(result.getRequest().getHeader(HttpHeaders.AUTHORIZATION).substring("Bearer ".length()),
				UUID.fromString(read(result, "$.id")), read(result, "$.email"), read(result, "$.name"));
	}

	private MvcResult signIn(String email, String password) throws Exception {
		String token = keycloak.signIn(email, password);
		return mvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)).andReturn();
	}

	// ---- requests ----

	protected MockHttpServletRequestBuilder as(Session session, MockHttpServletRequestBuilder request) {
		return request.header(HttpHeaders.AUTHORIZATION, "Bearer " + session.token());
	}

	protected MockHttpServletRequestBuilder getAs(Session session, String path, Object... vars) {
		return as(session, get(path, vars));
	}

	protected MockHttpServletRequestBuilder postAs(Session session, String path, Object body, Object... vars) {
		return as(session, post(path, vars)).contentType(MediaType.APPLICATION_JSON).content(toJson(body));
	}

	protected MockHttpServletRequestBuilder putAs(Session session, String path, Object body, Object... vars) {
		return as(session, put(path, vars)).contentType(MediaType.APPLICATION_JSON).content(toJson(body));
	}

	protected MockHttpServletRequestBuilder patchAs(Session session, String path, Object body, Object... vars) {
		return as(session, patch(path, vars)).contentType(MediaType.APPLICATION_JSON).content(toJson(body));
	}

	protected MockHttpServletRequestBuilder deleteAs(Session session, String path, Object... vars) {
		return as(session, delete(path, vars));
	}

	// ---- domain helpers ----

	protected UUID createProject(Session owner, String name) throws Exception {
		MvcResult result = mvc.perform(postAs(owner, "/api/projects", body("name", name, "description", "Test project")))
			.andExpect(status().isCreated())
			.andReturn();
		return UUID.fromString(read(result, "$.id"));
	}

	protected void addMember(Session owner, UUID projectId, Session member) throws Exception {
		mvc.perform(postAs(owner, "/api/projects/{id}/members", body("email", member.email()), projectId))
			.andExpect(status().isCreated());
	}

	protected UUID createTask(Session owner, UUID projectId, Map<String, Object> fields) throws Exception {
		MvcResult result = mvc.perform(postAs(owner, "/api/projects/{id}/tasks", fields, projectId))
			.andExpect(status().isCreated())
			.andReturn();
		return UUID.fromString(read(result, "$.id"));
	}

	protected void move(Session actor, UUID taskId, String status) throws Exception {
		mvc.perform(patchAs(actor, "/api/tasks/{id}/move", body("status", status), taskId)).andExpect(status().isOk());
	}

	// ---- JSON ----

	/** Builds a JSON object from alternating keys and values; null values are kept. */
	protected static Map<String, Object> body(Object... keysAndValues) {
		Map<String, Object> map = new LinkedHashMap<>();
		for (int i = 0; i < keysAndValues.length; i += 2) {
			map.put((String) keysAndValues[i], keysAndValues[i + 1]);
		}
		return map;
	}

	protected static List<String> list(String... values) {
		return Arrays.asList(values);
	}

	protected String toJson(Object value) {
		return json.writeValueAsString(value);
	}

	protected static <T> T read(MvcResult result, String path) throws Exception {
		return JsonPath.read(result.getResponse().getContentAsString(), path);
	}

	public record Session(String token, UUID userId, String email, String name) {
	}

}
