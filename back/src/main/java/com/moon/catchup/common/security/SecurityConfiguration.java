package com.moon.catchup.common.security;

import com.moon.catchup.common.http.ErrorCode;
import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * 로컬 Catchup의 상태 비저장 HTTP 인증과 접근 정책을 설정한다.
 * <p>쿠키는 SameSite Strict로 제한한다. 세션 기반 CSRF 토큰 대신 모든 변경 요청에서
 * Origin 일치와 사용자 정의 헤더를 요구하고 CORS를 개방하지 않는다.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfiguration {
    /** @return 매 비밀번호에 별도 난수 솔트를 적용하는 Spring Security 인코더 */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    }

    /**
     * 가입과 로그인, 소셜 제공자 조회 및 인증 완료 외의 요청에 검증된 계정을 요구한다.
     * @param http 보안 체인 구성기
     * @param sessionToken JWT 발급 및 검증
     * @param gate 계정 삭제와 자료 이전 요청의 동시 실행 제어
     * @param frontendPort 허용할 로컬 프론트 포트
     * @param jsonMapper 공통 오류 응답 직렬화
     * @return 서블릿 세션을 만들지 않는 보안 체인
     * @throws Exception 보안 구성에 실패한 경우
     */
    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, SessionToken sessionToken, AccountRequestGate gate,
            @Value("${catchup.ai.management.frontend-port}") int frontendPort, JsonMapper jsonMapper) throws Exception {
        SessionAuthenticationFilter filter = new SessionAuthenticationFilter(gate, sessionToken, frontendPort, jsonMapper);
        return http.csrf(csrf -> csrf.disable()).cors(cors -> cors.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable()).logout(logout -> logout.disable())
                .formLogin(form -> form.disable()).httpBasic(basic -> basic.disable())
                .addFilterBefore(filter, AnonymousAuthenticationFilter.class)
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, cause) -> filter.reject(response, ErrorCode.UNAUTHENTICATED))
                        .accessDeniedHandler((request, response, cause) -> filter.reject(response, ErrorCode.ACCESS_DENIED)))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.ASYNC).permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/auth/social").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/signup", "/api/auth/login",
                                "/api/auth/social/*/login", "/api/auth/social/*/callback").permitAll()
                        .anyRequest().authenticated()).build();
    }
}
