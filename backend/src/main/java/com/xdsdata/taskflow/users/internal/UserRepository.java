package com.xdsdata.taskflow.users.internal;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.xdsdata.taskflow.users.User;
import com.xdsdata.taskflow.users.UserStatus;
import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface UserRepository extends JpaRepository<User, UUID> {

	Optional<User> findByEmail(String email);

	Optional<User> findByKeycloakId(String keycloakId);

	boolean existsByEmail(String email);

	boolean existsByRoleInAndStatus(Collection<String> roles, UserStatus status);

	/**
	 * Locks one row with a full {@code FOR UPDATE}, which (unlike JPA's pessimistic write lock on PostgreSQL)
	 * also blocks new rows referencing the user, such as a project they create while being deleted.
	 */
	@Query(value = "select * from users where id = :id for update", nativeQuery = true)
	Optional<User> lockById(UUID id);

	/**
	 * Written in the database and never moved backwards, so two overlapping sign-outs cannot shorten each
	 * other; pending changes to the row are written first.
	 */
	@Modifying(flushAutomatically = true)
	@Query("update User u set u.sessionsRevokedAt = :at "
			+ "where u.id = :id and (u.sessionsRevokedAt is null or u.sessionsRevokedAt < :at)")
	int revokeSessions(UUID id, Instant at);

	/**
	 * Locks the matching rows so concurrent role and status changes cannot between them remove the last
	 * account able to administer accounts.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select u from User u where u.role in :roles and u.status = :status")
	List<User> lockByRoleInAndStatus(Collection<String> roles, UserStatus status);

}
