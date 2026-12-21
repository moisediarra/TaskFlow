package com.xdsdata.taskflow.auth.internal;

import java.util.UUID;
import java.util.function.Consumer;

import com.xdsdata.taskflow.common.AuthUser;
import com.xdsdata.taskflow.common.Roles;
import com.xdsdata.taskflow.common.error.UnauthorizedException;
import com.xdsdata.taskflow.users.User;
import com.xdsdata.taskflow.users.UserService;

import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;

/**
 * The checks every authenticated request passes, in one place: the token is one of ours and still valid
 * (signature, issuer, expiry), it names an account TaskFlow can use, that account is active, and it was
 * issued before the person was last signed out everywhere.
 */
@Component
public class TokenAuthentication {

	private static final String BEARER = "Bearer ";

	private final JwtDecoder jwtDecoder;

	private final KeycloakIdentities identities;

	private final UserService users;

	private final Roles roles;

	TokenAuthentication(JwtDecoder jwtDecoder, KeycloakIdentities identities, UserService users, Roles roles) {
		this.jwtDecoder = jwtDecoder;
		this.identities = identities;
		this.users = users;
		this.roles = roles;
	}

	/** Decodes a raw {@code Authorization} header value, then checks it. */
	public AuthUser authenticate(String authorizationHeader, Consumer<UUID> onIdentified) {
		if (authorizationHeader == null || !authorizationHeader.startsWith(BEARER)) {
			throw new UnauthorizedException("UNAUTHENTICATED", "Please sign in to continue.");
		}
		Jwt jwt;
		try {
			jwt = jwtDecoder.decode(authorizationHeader.substring(BEARER.length()).trim());
		}
		catch (JwtException ex) {
			throw sessionExpired();
		}
		return check(jwt, onIdentified);
	}

	/** Checks an already-decoded token (the REST filter chain decodes it for us). */
	public AuthUser check(Jwt jwt, Consumer<UUID> onIdentified) {
		User user = identities.resolve(jwt);
		onIdentified.accept(user.getId());
		if (!user.isActive()) {
			throw new UnauthorizedException("ACCOUNT_DEACTIVATED",
					"Your account has been deactivated. Please contact your IT Manager.");
		}
		if (!users.isSessionCurrent(user, jwt.getIssuedAt())) {
			throw sessionExpired();
		}
		return user.toAuthUser(roles);
	}

	private static UnauthorizedException sessionExpired() {
		return new UnauthorizedException("SESSION_EXPIRED", "Your session has expired. Please sign in again.");
	}

}
