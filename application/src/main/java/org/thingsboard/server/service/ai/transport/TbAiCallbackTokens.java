// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.ai.transport;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.jsonwebtoken.Claims;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.thingsboard.server.common.data.UserAuthDetails;
import org.thingsboard.server.config.ThingsboardSecurityConfiguration;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.security.auth.TokenOutdatingService;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.security.model.UserPrincipal;
import org.thingsboard.server.service.security.model.token.JwtTokenFactory;
import org.thingsboard.server.service.user.cache.UserAuthDetailsCache;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * The access token TB AI's calls back into ThingsBoard are made with during a turn. The turn starts with the token of the
 * browser request, which can expire while the turn still runs: a long answer, or a tool waiting for the user's approval.
 * So a token that expires within {@link #RENEW_BEFORE} is replaced by a new one for the same user and session, with the
 * checks a refresh makes: the token is not outdated by a logout or a credentials change, and the user still exists and
 * is active. Otherwise the token is used as it is, and ThingsBoard answers as it would to the browser.
 */
@Slf4j
@Component
@TbCoreComponent
public class TbAiCallbackTokens {

    static final Duration RENEW_BEFORE = Duration.ofMinutes(35);
    private static final String BEARER = ThingsboardSecurityConfiguration.BEARER_HEADER_PREFIX;

    private final JwtTokenFactory tokenFactory;
    private final TokenOutdatingService tokenOutdatingService;
    private final UserAuthDetailsCache userAuthDetailsCache;
    private final Clock clock;
    private final Cache<String, String> renewed = Caffeine.newBuilder()
            .expireAfterAccess(Duration.ofHours(2))
            .maximumSize(10_000)
            .build();

    public TbAiCallbackTokens(JwtTokenFactory tokenFactory, TokenOutdatingService tokenOutdatingService,
                              UserAuthDetailsCache userAuthDetailsCache) {
        this(tokenFactory, tokenOutdatingService, userAuthDetailsCache, Clock.systemUTC());
    }

    TbAiCallbackTokens(JwtTokenFactory tokenFactory, TokenOutdatingService tokenOutdatingService,
                       UserAuthDetailsCache userAuthDetailsCache, Clock clock) {
        this.tokenFactory = tokenFactory;
        this.tokenOutdatingService = tokenOutdatingService;
        this.userAuthDetailsCache = userAuthDetailsCache;
        this.clock = clock;
    }

    /** The Authorization header for one call back into ThingsBoard during the turn of {@code context}. */
    public String header(TbAiTurnContext context) {
        String header = context.tbAccessToken();
        SecurityUser user = context.user();
        if (header == null || user == null || !header.startsWith(BEARER)) {
            return header;
        }
        String original = header.substring(BEARER.length());
        String token = renewed.asMap().compute(original, (key, current) -> renewIfExpiring(user, current != null ? current : key));
        return BEARER + token;
    }

    private String renewIfExpiring(SecurityUser user, String token) {
        Claims claims;
        try {
            claims = tokenFactory.parseTokenClaims(token).getPayload();
        } catch (RuntimeException e) {
            return token;
        }
        Instant expiration = claims.getExpiration() != null ? claims.getExpiration().toInstant() : null;
        if (expiration == null || expiration.isAfter(clock.instant().plus(RENEW_BEFORE))) {
            return token;
        }
        try {
            return mayRenew(user, token) ? tokenFactory.createAccessJwtToken(user).token() : token;
        } catch (RuntimeException e) {
            log.warn("[{}][{}] Failed to renew the access token of an AI turn", user.getTenantId(), user.getId(), e);
            return token;
        }
    }

    private boolean mayRenew(SecurityUser user, String token) {
        if (user.getUserPrincipal() == null || user.getUserPrincipal().getType() != UserPrincipal.Type.USER_NAME) {
            return false;
        }
        if (tokenOutdatingService.isOutdated(token, user.getId())) {
            return false;
        }
        UserAuthDetails details = userAuthDetailsCache.getUserAuthDetails(user.getTenantId(), user.getId());
        return details != null && details.credentialsEnabled();
    }

}
