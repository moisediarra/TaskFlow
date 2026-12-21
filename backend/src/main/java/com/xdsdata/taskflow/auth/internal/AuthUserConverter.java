package com.xdsdata.taskflow.auth.internal;

import java.util.ArrayList;
import java.util.List;

import com.xdsdata.taskflow.common.AuthUser;
import com.xdsdata.taskflow.common.Permission;
import com.xdsdata.taskflow.common.error.UnauthorizedException;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.stereotype.Component;

/**
 * Turns a validated Keycloak access token into the request's principal: the TaskFlow profile of the account
 * it was issued to, with the role the realm grants. The profile is read on every request, so a change an IT
 * Manager makes takes effect immediately instead of when the token expires.
 */
@Component
class AuthUserConverter implements Converter<Jwt, AbstractAuthenticationToken> {

	private final TokenAuthentication tokens;

	AuthUserConverter(TokenAuthentication tokens) {
		this.tokens = tokens;
	}

	@Override
	public AbstractAuthenticationToken convert(Jwt jwt) {
		AuthUser user;
		try {
			user = tokens.check(jwt, id -> {
			});
		}
		catch (UnauthorizedException ex) {
			// Raised inside the filter chain, where only an AuthenticationException produces a 401.
			throw new InvalidBearerTokenException(ex.getMessage(), ex);
		}
		return UsernamePasswordAuthenticationToken.authenticated(user, jwt, authorities(user));
	}

	/**
	 * The role's own authority, plus one per permission it carries. Endpoints check the permissions, so a
	 * role added to {@code app.roles} reaches the same endpoints as any other role granting the same things.
	 */
	private static List<SimpleGrantedAuthority> authorities(AuthUser user) {
		List<SimpleGrantedAuthority> authorities = new ArrayList<>();
		authorities.add(new SimpleGrantedAuthority(user.role().authority()));
		for (Permission permission : user.role().permissions()) {
			authorities.add(new SimpleGrantedAuthority(permission.authority()));
		}
		return List.copyOf(authorities);
	}

}
