package com.moon.verification;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.matches;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import javax.imageio.ImageIO;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.service.ai.OpenAiParagraphGenerationProvider;
import com.moon.catchup.storage.source.SourceAttachmentStorage;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 폐기형 브라우저 앱 안에서만 문서 이미지와 AI 응답을 제공한다. */
@TestConfiguration(proxyBeanMethods = false)
public class BrowserDocumentFixtures {
    /** 브라우저 요청에 쓰는 메모리 저장소를 만든다.
     * @return 앱 종료와 함께 폐기되는 이미지 저장소
     * @throws IOException 저장소 입력 스트림 처리 실패
     */
    @Bean
    @Primary
    public SourceAttachmentStorage browserStorage() throws IOException {
        Map<String, byte[]> files = new ConcurrentHashMap<>();
        SourceAttachmentStorage storage = mock(SourceAttachmentStorage.class);
        doAnswer(call -> {
            InputStream input = call.getArgument(3);
            files.put(call.getArgument(0), input.readAllBytes());
            return null;
        }).when(storage).put(anyString(), anyString(), anyLong(), any());
        when(storage.read(anyString(), any())).thenAnswer(call ->
                new ByteArrayInputStream(files.get(call.getArgument(0, String.class))));
        doAnswer(call -> {
            files.remove(call.getArgument(0, String.class));
            return null;
        }).when(storage).delete(anyString());
        return storage;
    }

    /** 계정별 레퍼런스 분석 한도와 요청별 대화 응답을 재현하는 제공자를 만든다.
     * @return 실제 문서 서비스에 검토·편집·실패 시나리오별 JSON 행을 전달하는 제공자
     */
    @Bean
    @Primary
    public OpenAiParagraphGenerationProvider browserProvider() {
        OpenAiParagraphGenerationProvider provider = mock(OpenAiParagraphGenerationProvider.class);
        when(provider.extractSources(anyList(), anyMap())).thenAnswer(call ->
                extractSampleSources(call.getArgument(0)));
        // 격리 앱 안에서만 같은 계정과 합성 자료의 첫 분석을 한도 오류로 처리한다.
        Set<String> limitedReferences = ConcurrentHashMap.newKeySet();
        String quotaInput = "^\\[AUTO\\]\\n한도테스트 [a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$";
        when(provider.analyzeReference(matches(quotaInput), eq(List.<String>of()))).thenAnswer(call -> {
            UUID ownerId = CurrentUser.id();
            if (ownerId == null) throw new ApiException(ErrorCode.UNAUTHENTICATED);
            String input = call.getArgument(0, String.class);
            if (limitedReferences.add(ownerId + "/" + input)) {
                throw new ApiException(ErrorCode.AI_GENERATION_USAGE_LIMIT);
            }
            return Map.of("layout", "한 단 구성", "style", "간결한 문장",
                    "sequence", "요약 후 상세 설명", "size", "본문 11pt", "color", "검정");
        });
        Map<String, CountDownLatch> deliveries = new ConcurrentHashMap<>();
        when(provider.streamDocumentChat(anyString(), anyString(), any())).thenAnswer(call -> {
            JsonMapper mapper = JsonMapper.shared();
            JsonNode prompt = mapper.readTree(call.getArgument(0, String.class));
            String message = prompt.path("message").asString();
            Consumer<String> delta = call.getArgument(2);
            JsonNode selection = prompt.path("selection");
            boolean fail = "복원 검증".equals(message);
            boolean fresh = message.startsWith("대기/새-");
            String answer = "";
            if (selection.has("questionId")) {
                String answerText = fresh ? "새 답변" : "검증한 답변";
                answer = mapper.writeValueAsString(Map.of("type", "document_operation", "operation",
                        Map.of("type", "UPDATE_ANSWER", "questionId", selection.path("questionId").asString(),
                                "answer", fail ? "미확정 답변" : answerText))) + "\n";
                if (fail) {
                    delta.accept(answer);
                    throw new IllegalStateException("Simulated interruption");
                }
                if (!message.startsWith("대기/")) return answer;
            }
            if ("수신 확인".equals(message) || "점진 수신".equals(message) || message.startsWith("대기/")) {
                UUID requestId = UUID.fromString(prompt.path("context").path("testRequestId").asString());
                String key = CurrentUser.id() + "/" + requestId;
                if ("수신 확인".equals(message)) {
                    CountDownLatch pending = deliveries.get(key);
                    if (pending == null) throw new IllegalStateException("No pending request");
                    pending.countDown();
                    return mapper.writeValueAsString(Map.of("type", "message_delta", "text", "수신 확인됨"));
                }
                CountDownLatch latch = new CountDownLatch(1);
                if (deliveries.putIfAbsent(key, latch) != null) throw new IllegalStateException("Duplicate request");
                try {
                    String prefix = fresh ? "신규 " : "화면 ";
                    String first = mapper.writeValueAsString(Map.of("type", "message_delta", "text", prefix + "첫 응답")) + "\n";
                    delta.accept(first + answer);
                    if (!latch.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("Missing screen receipt");
                    String last = mapper.writeValueAsString(Map.of("type", "message_delta", "text", prefix + "마지막 응답")) + "\n";
                    delta.accept(last);
                    return first + answer + last;
                } finally {
                    deliveries.remove(key, latch);
                }
            }
            String edit = mapper.writeValueAsString(Map.of("type", "document_operation", "operation",
                    Map.of("type", "UPDATE_BLOCK", "pageId", selection.path("pageId").asString(),
                            "blockId", selection.path("blockId").asString(),
                            "changes", Map.of("text", fail ? "미확정 본문" : "승인된 본문")))) + "\n";
            String review = mapper.writeValueAsString(Map.of("type", "guide_review",
                    "conflict", !fail, "reason", "작성 지침 충돌")) + "\n";
            String output = ("가이드 적용".equals(message) ? "" : review) + edit;
            delta.accept(output);
            if (fail) throw new IllegalStateException("Simulated interruption");
            return output;
        });
        return provider;
    }

    /**
     * 소스 서비스가 검증하고 JPEG로 변환한 브라우저 합성 표본 한 장의 추출 응답을 만든다.
     * @param imageList 소스 추출 요청의 이미지 데이터 URL 목록
     * @return 폭 501~503의 후보 또는 폭 506의 잘못된 제공자 응답
     * @throws ApiException 미인증, 사용 한도, 연결 해제 또는 지원하지 않는 표본
     * @throws IOException JPEG를 읽을 수 없는 경우
     */
    private static String extractSampleSources(List<String> imageList) throws IOException {
        if (CurrentUser.id() == null) throw new ApiException(ErrorCode.UNAUTHENTICATED);
        String prefix = "data:image/jpeg;base64,";
        if (imageList.size() != 1 || !imageList.getFirst().startsWith(prefix)) {
            throw new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
        }
        byte[] bytes = Base64.getDecoder().decode(imageList.getFirst().substring(prefix.length()));
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
        if (image == null || image.getHeight() != 180) {
            throw new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
        }
        return switch (image.getWidth()) {
            case 501 -> """
                    {"candidates":[{"sourceType":"CAREER_HISTORY","sourceName":"개발",
                    "evidence":"Blue Lab 2020-01","organization":"Blue Lab","historyType":"WORK",
                    "role":"개발","startMonth":"2020-01","endMonth":"","description":""}]}
                    """;
            case 502 -> """
                    {"candidates":[
                    {"sourceType":"EXPERIENCE","sourceName":"검색","evidence":"검색 API 구현",
                    "title":"검색 API","organization":"","startMonth":"","endMonth":"",
                    "contribution":"검색 API 구현","outcome":"","technologies":""},
                    {"sourceType":"EXPERIENCE","sourceName":"검색2","evidence":"검색 API 구현",
                    "title":"검색 API","organization":"","startMonth":"","endMonth":"",
                    "contribution":"","outcome":"","technologies":""}]}
                    """;
            case 503 -> """
                    {"candidates":[{"sourceType":"CERTIFICATION","sourceName":"SQLD",
                    "evidence":"SQLD 2023-01-02","name":"SQLD","issuer":"","issuedOn":"2023-01-02","expiresOn":""}]}
                    """;
            case 504 -> throw new ApiException(ErrorCode.AI_GENERATION_USAGE_LIMIT);
            case 505 -> throw new ApiException(ErrorCode.AI_GENERATION_PLAN_ACCESS_REQUIRED);
            case 506 -> "{";
            default -> throw new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
        };
    }
}
