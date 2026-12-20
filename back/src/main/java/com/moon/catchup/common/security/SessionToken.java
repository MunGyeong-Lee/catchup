package com.moon.catchup.common.security;

import java.security.SecureRandom;
import java.text.ParseException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import com.moon.catchup.domain.auth.UserSessionVo;
import com.moon.catchup.service.auth.AuthService;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Catchup API 전용 JWT의 서명과 발급 조건을 확인한다.
 * <p>서명 키를 지정하지 않은 로컬 설치는 프로세스 재시작 시 이전 로그인이 만료된다.
 */
@Component
public final class SessionToken {
    public static final String COOKIE = "catchup_session";
    private static final String ISSUER = "catchup";
    private static final String AUDIENCE = "catchup-api";
    private final byte[] key;
    private final AuthService authService;

    /**
     * 최소 256비트의 운영 키를 읽거나 재시작마다 난수를 생성한다.
     * @param encodedKey Base64 키. 미지정 시 임시 키
     * @param authService 세션 확인 서비스
     */
    public SessionToken(@Value("${CATCHUP_JWT_SECRET_BASE64:}") String encodedKey, AuthService authService) {
        this.authService = authService;
        if (encodedKey.isEmpty()) {
            this.key = new byte[32];
            new SecureRandom().nextBytes(this.key);
        } else {
            this.key = Base64.getDecoder().decode(encodedKey);
            if (this.key.length < 32) throw new IllegalArgumentException("JWT signing key is too short");
        }
    }

    /**
     * 서버 세션의 만료 시각과 식별자를 JWT에 고정한다.
     * @param session 발급한 로그인 세션
     * @return 서명된 JWT
     */
    public String issue(UserSessionVo session) {
        JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(ISSUER).audience(AUDIENCE)
                .subject(session.getUserId().toString()).jwtID(session.getSessionId().toString())
                .issueTime(Date.from(session.getExpiresAt().minus(1, ChronoUnit.HOURS)))
                .expirationTime(Date.from(session.getExpiresAt())).build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).type(JOSEObjectType.JWT).build(), claims);
        try {
            jwt.sign(new MACSigner(this.key));
            return jwt.serialize();
        } catch (JOSEException exception) {
            throw new IllegalStateException("Cannot issue session token", exception);
        }
    }

    /**
     * 서명을 먼저 검증한 뒤 서비스, 만료 시간, 서버의 폐기 여부를 확인한다.
     * @param token 쿠키 원문
     * @return 현재 세션. 잘못된 토큰과 폐기된 세션은 null
     */
    public UserSessionVo verify(String token) {
        try {
            SignedJWT jwt = SignedJWT.parse(token);
            if (!JWSAlgorithm.HS256.equals(jwt.getHeader().getAlgorithm())
                    || !JOSEObjectType.JWT.equals(jwt.getHeader().getType())
                    || !jwt.verify(new MACVerifier(this.key))) return null;
            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            Instant now = Instant.now();
            if (!ISSUER.equals(claims.getIssuer()) || !List.of(AUDIENCE).equals(claims.getAudience())
                    || claims.getExpirationTime() == null || claims.getIssueTime() == null
                    || claims.getSubject() == null || claims.getJWTID() == null
                    || !claims.getExpirationTime().toInstant().isAfter(now)
                    || claims.getIssueTime().toInstant().isAfter(now)
                    || !claims.getIssueTime().toInstant().plus(1, ChronoUnit.HOURS)
                            .equals(claims.getExpirationTime().toInstant())) return null;
            UserSessionVo user = this.authService.findSession(UUID.fromString(claims.getJWTID()),
                    UUID.fromString(claims.getSubject()));
            return user != null && user.getExpiresAt().equals(claims.getExpirationTime().toInstant()) ? user : null;
        } catch (JOSEException | ParseException | IllegalArgumentException exception) {
            return null;
        }
    }
}
