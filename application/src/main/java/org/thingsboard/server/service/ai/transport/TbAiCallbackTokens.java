// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.ai.transport;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.security.auth.TokenOutdatingService;
import org.thingsboard.server.service.security.auth.jwt.settings.JwtSettingsService;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.security.model.UserPrincipal;
import org.thingsboard.server.service.security.model.token.AccessJwtToken;
import org.thingsboard.server.service.security.model.token.JwtTokenFactory;
import org.thingsboard.server.service.security.system.SystemSecurityService;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;

import static org.thingsboard.server.config.ThingsboardSecurityConfiguration.BEARER_HEADER_PREFIX;

/**
 * Renews the browser's access token of an AI turn before it expires, so TB AI's calls back into ThingsBoard keep working
 * during a long turn. The new token is minted the way reports mint one, for the same user and session.
 */
@Slf4j
@Component
@TbCoreComponent
@RequiredArgsConstructor
public class TbAiCallbackTokens {

    // Every callback checks the token, so the margin only has to outlast the longest gap between two callbacks of a
    // turn: a tool waiting for the user's approval, up to 25 minutes on TB AI's side. A shorter token lifetime caps it
    // just below the lifetime, so a fresh token is not minted again on every call.
    private static final Duration MAX_RENEW_BEFORE = Duration.ofMinutes(35);
    private static final Duration FRESH_TOKEN_SLACK = Duration.ofMinutes(1);

    private final SystemSecurityService systemSecurityService;
    private final JwtTokenFactory tokenFactory;
    private final TokenOutdatingService tokenOutdatingService;
    private final JwtSettingsService jwtSettingsService;
    private final Cache<String, Renewal> renewals = Caffeine.newBuilder()
            .expireAfterAccess(Duration.ofHours(2))
            .maximumSize(10_000)
            .build();

    private record Renewal(String token, Instant expiresAt) {}

    public String header(TbAiTurnContext context) {
        String header = context.tbAccessToken();
        SecurityUser user = context.user();
        if (header == null || user == null || !header.startsWith(BEARER_HEADER_PREFIX)) {
            return header;
        }
        String original = header.substring(BEARER_HEADER_PREFIX.length());
        Renewal current = renewals.getIfPresent(original);
        if (current == null) {
            current = new Renewal(original, expirationOf(original));
        }
        Instant now = Instant.now();
        if (current.expiresAt() == null || !current.expiresAt().isAfter(now) || current.expiresAt().isAfter(now.plus(renewBefore()))) {
            return BEARER_HEADER_PREFIX + current.token();
        }
        Renewal renewal = renew(user, current.token());
        if (renewal == null) {
            return BEARER_HEADER_PREFIX + current.token();
        }
        renewals.put(original, renewal);
        return BEARER_HEADER_PREFIX + renewal.token();
    }

    private Duration renewBefore() {
        Duration lifetime = Duration.ofSeconds(jwtSettingsService.getJwtSettings().getTokenExpirationTime());
        Duration belowLifetime = lifetime.compareTo(FRESH_TOKEN_SLACK.multipliedBy(2)) > 0 ? lifetime.minus(FRESH_TOKEN_SLACK) : lifetime.dividedBy(2);
        return belowLifetime.compareTo(MAX_RENEW_BEFORE) < 0 ? belowLifetime : MAX_RENEW_BEFORE;
    }

    private Instant expirationOf(String token) {
        try {
            Date expiration = tokenFactory.parseTokenClaims(token).getPayload().getExpiration();
            return expiration != null ? expiration.toInstant() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private Renewal renew(SecurityUser user, String token) {
        if (user.getUserPrincipal() == null || user.getUserPrincipal().getType() != UserPrincipal.Type.USER_NAME) {
            return null;
        }
        try {
            if (tokenOutdatingService.isOutdated(token, user.getId())) {
                return null;
            }
            AccessJwtToken renewed = systemSecurityService.createUserAccessToken(user.getTenantId(), user.getId(), user.getSessionId());
            return new Renewal(renewed.token(), renewed.getClaims().getExpiration().toInstant());
        } catch (Exception e) {
            log.warn("[{}][{}] Failed to renew the access token of an AI turn", user.getTenantId(), user.getId(), e);
            return null;
        }
    }

}
