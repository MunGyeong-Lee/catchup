package com.moon.catchup.common.security;

import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * 인증 도입 전의 익명 API 계약 테스트에서만 기존 요청과 미이관 표본을 사용한다.
 * <p>운영 아티팩트에는 포함하지 않는다. 인증 통합 테스트는 catchup.test.legacy=false로 실행한다.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "catchup.test.legacy", havingValue = "true", matchIfMissing = true)
public class LegacyTestSecurity {
    /**
     * 레거시 테스트의 요청에만 인증 전 계약을 적용한다.
     * @param http 테스트 보안 설정
     * @return 기존 컨트롤러 테스트용 체인
     * @throws Exception 체인 생성에 실패한 경우
     */
    @Bean
    @Order(0)
    public SecurityFilterChain legacyChain(HttpSecurity http) throws Exception {
        return http.securityMatcher(request -> true).csrf(csrf -> csrf.disable())
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll()).build();
    }

    /** @return 미이관 테스트 문서만 조회하는 워커 */
    @Bean
    @Primary
    public JobUserScope legacyJobScope() {
        return new JobUserScope() {
            @Override
            public void runAs(UUID userId, Runnable action) {
                action.run();
            }
        };
    }
}
