package com.xdsdata.taskflow.auth;

import java.util.UUID;
import java.util.function.Consumer;

import com.xdsdata.taskflow.auth.internal.TokenAuthentication;
import com.xdsdata.taskflow.common.AuthUser;
import com.xdsdata.taskflow.common.error.UnauthorizedException;

import org.springframework.stereotype.Service;

/**
 * Public API of the auth module for checking an access token outside the REST filter chain: the real-time
 * connection, whose STOMP CONNECT frame carries the same Keycloak token as an API request (browsers cannot
 * set an Authorization header on a WebSocket handshake).
 */
@Service
public class AccessTokens {

	private final TokenAuthentication tokens;

	AccessTokens(TokenAuthentication tokens) {
		this.tokens = tokens;
	}

	/**
	 * Checks a {@code Bearer ...} value and answers who sent it.
	 * @param onIdentified called as soon as the account is known, before it is checked for being active and
	 * signed in; lets a caller record the connection it is about to accept, so one racing a sign-out is
	 * closed either by that check or by the sign-out itself
	 * @throws UnauthorizedException when the token is missing, invalid, or no longer usable
	 */
	public AuthUser authenticate(String authorizationHeader, Consumer<UUID> onIdentified) {
		return tokens.authenticate(authorizationHeader, onIdentified);
	}

}
