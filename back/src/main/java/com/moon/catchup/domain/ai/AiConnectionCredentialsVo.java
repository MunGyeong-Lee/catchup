package com.moon.catchup.domain.ai;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import lombok.Getter;

/** 검증된 계정 등록과 해당 등록에만 사용할 OpenAI 자격을 보관한다. */
@Getter
public final class AiConnectionCredentialsVo {
    private static final String DIRECT_SCOPE = "chatgpt.tokens.use.direct";

    /** 디스크에 기록하는 등록의 세션 상태다. */
    public enum State {
        ACTIVE, SIGN_IN_REQUIRED, REVOCATION_UNCONFIRMED, REVOKED
    }

    private final AiAccountIdentityVo identity;
    private final State state;
    @JsonIgnore
    private final String accessToken;
    @JsonIgnore
    private final String refreshToken;
    @JsonIgnore
    private final String idToken;
    private final Instant expiresAt;
    private final Set<String> scopes;

    private AiConnectionCredentialsVo(AiAccountIdentityVo identity, State state, String accessToken,
            String refreshToken, String idToken, Instant expiresAt, Set<String> scopes) {
        this.identity = identity;
        this.state = state;
        this.accessToken = accessToken;
        this.refreshToken = refreshToken;
        this.idToken = idToken;
        this.expiresAt = expiresAt;
        this.scopes = scopes;
    }

    /**
     * 검증된 등록의 활성 자격을 구성한다.
     *
     * @param identity 검증된 등록 신원
     * @param accessToken 제공자가 반환한 접근 토큰
     * @param refreshToken 제공자가 반환한 갱신 토큰 또는 미부여 시 null
     * @param idToken 검증된 ID 토큰
     * @param expiresAt 접근 토큰의 만료 시각
     * @param scopes 제공자가 실제 부여한 권한
     * @return 활성 자격
     * @throws IllegalArgumentException 필수 토큰이 비어 있는 경우
     */
    public static AiConnectionCredentialsVo of(AiAccountIdentityVo identity, String accessToken,
            String refreshToken, String idToken, Instant expiresAt, Set<String> scopes) {
        if (accessToken == null || accessToken.isBlank() || idToken == null || idToken.isBlank()
                || (refreshToken != null && refreshToken.isBlank())) {
            throw new IllegalArgumentException("ChatGPT credential tokens are incomplete.");
        }
        return new AiConnectionCredentialsVo(Objects.requireNonNull(identity), State.ACTIVE,
                accessToken, refreshToken, idToken, Objects.requireNonNull(expiresAt), Set.copyOf(scopes));
    }

    /**
     * 토큰을 제거하고 추후 로그인에 필요한 등록 신원만 남긴다.
     *
     * @param identity 다시 로그인할 때 사용할 검증된 등록 신원
     * @param state 토큰을 사용할 수 없는 세션 상태
     * @return 자격이 제거된 등록
     * @throws IllegalArgumentException 활성 상태를 전달한 경우
     */
    public static AiConnectionCredentialsVo withoutTokens(AiAccountIdentityVo identity, State state) {
        if (Objects.requireNonNull(state) == State.ACTIVE) {
            throw new IllegalArgumentException("An active connection requires tokens.");
        }
        return new AiConnectionCredentialsVo(Objects.requireNonNull(identity), state, null, null, null, null, Set.of());
    }

    /**
     * 로그인 여부와 별개로 OpenAI가 플랜 사용 권한을 부여했는지 확인한다.
     *
     * @return 플랜 사용 권한 보유 여부
     */
    public boolean hasDirectScope() {
        return this.scopes.contains(DIRECT_SCOPE);
    }
}
