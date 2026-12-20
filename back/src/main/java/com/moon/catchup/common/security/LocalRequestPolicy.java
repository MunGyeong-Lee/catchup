package com.moon.catchup.common.security;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;

/** 로컬 요청의 출처와 상태 변경에 필요한 브라우저 요청 조건을 정의한다. */
public final class LocalRequestPolicy {
    private static final String REQUEST_HEADER = "X-Catchup-Request";
    private static final Set<String> LOOPBACK_ADDRESSES = Set.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1");

    /** 인스턴스 없이 요청별로 판정한다. */
    private LocalRequestPolicy() {
    }

    /**
     * 브라우저의 교차 출처 요청을 거절하고 프록시가 전달한 원래 Host를 확인한다.
     * @param request 원본 요청
     * @param response 인증 결과 캐시를 금지할 응답
     * @param frontendPort 로컬 프론트 포트
     * @throws ApiException 허용되지 않은 요청 출처 또는 CSRF 방어 헤더 누락
     */
    public static void validate(HttpServletRequest request, HttpServletResponse response, int frontendPort) {
        boolean mutation = !Set.of("GET", "HEAD", "OPTIONS").contains(request.getMethod());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        String host = getSingleHeader(request, HttpHeaders.HOST);
        if (host == null || !LOOPBACK_ADDRESSES.contains(request.getRemoteAddr())) {
            throw forbidden();
        }
        host = host.toLowerCase(Locale.ROOT);
        if (!isAllowedHost(host, request.getLocalPort()) && !isAllowedHost(host, frontendPort)) {
            throw forbidden();
        }
        String origin = getSingleHeader(request, HttpHeaders.ORIGIN);
        String fetchSite = getSingleHeader(request, "Sec-Fetch-Site");
        if ((origin != null && !(request.getScheme() + "://" + host).equals(origin))
                || (fetchSite != null && !"same-origin".equals(fetchSite) && !"none".equals(fetchSite))
                || (mutation && (origin == null || !"1".equals(getSingleHeader(request, REQUEST_HEADER))))) {
            throw forbidden();
        }
    }

    private static String getSingleHeader(HttpServletRequest request, String name) {
        List<String> valueList = Collections.list(request.getHeaders(name));
        if (valueList.size() > 1) {
            throw forbidden();
        }
        return valueList.isEmpty() ? null : valueList.getFirst();
    }

    private static boolean isAllowedHost(String host, int port) {
        return host.equals("localhost:" + port) || host.equals("127.0.0.1:" + port) || host.equals("[::1]:" + port)
                || (port == 80 && Set.of("localhost", "127.0.0.1", "[::1]").contains(host));
    }

    private static ApiException forbidden() {
        return new ApiException(ErrorCode.ACCESS_DENIED);
    }
}
