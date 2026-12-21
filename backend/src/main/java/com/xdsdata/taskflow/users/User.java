package com.xdsdata.taskflow.users;

import java.time.Instant;
import java.util.UUID;

import com.xdsdata.taskflow.common.AuthUser;
import com.xdsdata.taskflow.common.Emails;
import com.xdsdata.taskflow.common.Roles;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.UpdateTimestamp;

/**
 * A TaskFlow account: the profile and the work, for a person whose credentials live in Keycloak. Updates
 * write only the changed columns, so concurrent changes to different fields (an IT Manager deactivating
 * someone while they edit their profile) never undo each other.
 */
@Entity
@Table(name = "users")
@DynamicUpdate
public class User {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	/**
	 * The {@code sub} of the Keycloak account this profile belongs to. Null only for a profile that predates
	 * Keycloak; it is filled in when its owner first signs in with a verified matching email.
	 */
	@Column(name = "keycloak_id", length = 36, unique = true)
	private String keycloakId;

	@Column(nullable = false, length = 100)
	private String name;

	@Column(nullable = false, length = 254, unique = true)
	private String email;

	/** Name of the role, as {@code app.roles} and the Keycloak realm spell it; resolved through {@link Roles}. */
	@Column(nullable = false, length = 40)
	private String role;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private UserStatus status = UserStatus.ACTIVE;

	@Column(name = "job_title", length = 100)
	private String jobTitle;

	@Column(length = 500)
	private String avatar;

	/**
	 * When this person was last signed out everywhere (UserService#endSessions). Access tokens Keycloak
	 * issued before that moment are refused, which closes the gap until the token would expire on its own.
	 */
	@Column(name = "sessions_revoked_at")
	private Instant sessionsRevokedAt;

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@UpdateTimestamp
	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected User() {
	}

	public User(String keycloakId, String name, String email, String role, String jobTitle) {
		this.keycloakId = keycloakId;
		this.name = name.trim();
		this.email = Emails.normalize(email);
		this.role = role;
		this.jobTitle = blankToNull(jobTitle);
	}

	/** Claims the profile for a Keycloak account, for a row created before Keycloak or outside TaskFlow. */
	public void linkTo(String keycloakId) {
		this.keycloakId = keycloakId;
	}

	public void updateProfile(String name, String jobTitle) {
		this.name = name.trim();
		this.jobTitle = blankToNull(jobTitle);
	}

	/** Account details an IT Manager can correct; the email is the sign-in name. */
	public void updateDetails(String name, String email, String jobTitle) {
		updateProfile(name, jobTitle);
		this.email = Emails.normalize(email);
	}

	public void changeEmail(String email) {
		this.email = Emails.normalize(email);
	}

	public void changeRole(String role) {
		this.role = role;
	}

	public void changeStatus(UserStatus status) {
		this.status = status;
	}

	/** Refuses every access token issued up to {@code at}; see {@link #sessionsRevokedAt}. */
	public void revokeSessions(Instant at) {
		this.sessionsRevokedAt = at;
	}

	public boolean isActive() {
		return status == UserStatus.ACTIVE;
	}

	public AuthUser toAuthUser(Roles roles) {
		return new AuthUser(id, name, email, roles.byName(role));
	}

	private static String blankToNull(String value) {
		return value == null || value.isBlank() ? null : value.trim();
	}

	public UUID getId() {
		return id;
	}

	public String getKeycloakId() {
		return keycloakId;
	}

	public String getName() {
		return name;
	}

	public String getEmail() {
		return email;
	}

	/** The role's name. Use {@link Roles#byName(String)} to learn what it permits. */
	public String getRole() {
		return role;
	}

	public UserStatus getStatus() {
		return status;
	}

	public String getJobTitle() {
		return jobTitle;
	}

	public String getAvatar() {
		return avatar;
	}

	public Instant getSessionsRevokedAt() {
		return sessionsRevokedAt;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getUpdatedAt() {
		return updatedAt;
	}

}
