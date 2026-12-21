package com.moon.catchup.controller.auth;

import java.util.List;
import java.util.Set;

import com.moon.catchup.common.security.SessionToken;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.HeaderParameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 모든 업무 API에 공통 인증 쿠키와 변경 요청의 출처 보호 계약을 명시한다. */
@Configuration(proxyBeanMethods = false)
public class AuthOpenApi {
    /** @return 공개 API를 제외하고 로그인 요구 사항을 추가하는 문서 구성기 */
    @Bean
    public OpenApiCustomizer accountSecurity() {
        return api -> {
            api.getComponents().addSecuritySchemes("CatchupSession", new SecurityScheme()
                    .type(SecurityScheme.Type.APIKEY).in(SecurityScheme.In.COOKIE).name(SessionToken.COOKIE)
                    .description("로그인 후 1시간 동안 유효한 HttpOnly JWT. 로그아웃하면 즉시 폐기됩니다."));
            api.getPaths().forEach((path, item) -> item.readOperationsMap().forEach((method, operation) -> {
                if (!Set.of("/api/auth/signup", "/api/auth/login", "/api/auth/social",
                        "/api/auth/social/{provider}/login", "/api/auth/social/{provider}/callback").contains(path)) {
                    operation.addSecurityItem(new SecurityRequirement().addList("CatchupSession"));
                    operation.getResponses().putIfAbsent("401", new ApiResponse().description("인증 누락, 폐기 또는 만료"));
                }
                operation.getResponses().putIfAbsent("403", new ApiResponse().description("허용되지 않은 요청 출처 또는 권한"));
                if (Set.of(PathItem.HttpMethod.POST, PathItem.HttpMethod.PUT,
                        PathItem.HttpMethod.PATCH, PathItem.HttpMethod.DELETE).contains(method)
                        && (operation.getParameters() == null || operation.getParameters().stream()
                        .noneMatch(parameter -> "X-Catchup-Request".equalsIgnoreCase(parameter.getName())))) {
                    operation.addParametersItem(new HeaderParameter().name("X-Catchup-Request").required(true)
                            .description("교차 출처 요청 방지. Host와 일치하는 Origin도 필요합니다.")
                            .schema(new StringSchema()._enum(List.of("1"))));
                }
            }));
        };
    }
}
