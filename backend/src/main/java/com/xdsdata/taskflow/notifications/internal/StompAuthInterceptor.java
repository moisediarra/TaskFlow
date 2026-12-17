package com.xdsdata.taskflow.notifications.internal;

import java.security.Principal;

import com.xdsdata.taskflow.auth.AccessTokens;
import com.xdsdata.taskflow.common.AuthUser;
import com.xdsdata.taskflow.common.error.UnauthorizedException;

import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;

/**
 * Authenticates the STOMP CONNECT frame with the same Keycloak access token as the REST API (browsers cannot
 * send an Authorization header on the WebSocket handshake). A client may only subscribe to its own
 * notification queue and may never send messages.
 */
@Component
class StompAuthInterceptor implements ChannelInterceptor {

	static final String SUBSCRIPTION = "/user" + NotificationPush.USER_QUEUE;

	private final AccessTokens accessTokens;

	private final LiveConnections liveConnections;

	StompAuthInterceptor(AccessTokens accessTokens, LiveConnections liveConnections) {
		this.accessTokens = accessTokens;
		this.liveConnections = liveConnections;
	}

	@Override
	public Message<?> preSend(Message<?> message, MessageChannel channel) {
		StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
		if (accessor == null || accessor.getCommand() == null) {
			return message;
		}
		StompCommand command = accessor.getCommand();
		if (command == StompCommand.CONNECT) {
			accessor.setUser(authenticate(accessor.getSessionId(), accessor.getFirstNativeHeader("Authorization")));
		}
		else if (command == StompCommand.SUBSCRIBE) {
			if (accessor.getUser() == null || !SUBSCRIPTION.equals(accessor.getDestination())) {
				throw new MessageDeliveryException("Subscription not allowed");
			}
		}
		else if (command == StompCommand.SEND) {
			throw new MessageDeliveryException("Sending messages is not supported");
		}
		return message;
	}

	private Principal authenticate(String sessionId, String authorization) {
		AuthUser user;
		try {
			// The connection is recorded as soon as its owner is known, before the rest of the checks: one
			// racing a sign-out is then either refused by them or closed by the sign-out itself.
			user = accessTokens.authenticate(authorization, userId -> liveConnections.claimedBy(sessionId, userId));
		}
		catch (UnauthorizedException ex) {
			throw new MessageDeliveryException(ex.getMessage());
		}
		return new StompPrincipal(user.id().toString());
	}

	/** The principal name is the user id, which is what notifications are addressed to. */
	record StompPrincipal(String name) implements Principal {

		@Override
		public String getName() {
			return name;
		}

	}

}
