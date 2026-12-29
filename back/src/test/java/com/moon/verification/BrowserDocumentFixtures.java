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
import java.util.ArrayList;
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
        when(provider.streamDocumentChat(anyString(), anyString(), anyList(), any())).thenAnswer(call -> {
            String input = call.getArgument(0);
            List<String> imageList = call.getArgument(2);
            Consumer<String> delta = call.getArgument(3);
            JsonNode prompt = JsonMapper.shared().readTree(input);
            if (!prompt.has("visual")) {
                return provider.streamDocumentChat(input, call.getArgument(1, String.class), delta);
            }
            verifyVisualSources(prompt, call.getArgument(1, String.class));
            return streamVisualSample(prompt, imageList, delta);
        });
        return provider;
    }

    /**
     * 미분석 레퍼런스와 지원자 소재, 가이드가 선택 순서대로 전달되는지 확인한다.
     * @param prompt 제공자에 전달된 문서 요청
     * @param instructions 최초 분석 및 검토 지시
     * @throws IllegalStateException 자료나 단계별 지시가 빠진 경우
     */
    private static void verifyVisualSources(JsonNode prompt, String instructions) {
        JsonNode sources = prompt.path("sources");
        JsonNode reference = sources.path(0);
        JsonNode material = sources.path(1);
        JsonNode guide = sources.path(2);
        String facts = "이서윤\n지원동기 · 누구나 쉽게 쓰는 서비스를 만들고 싶습니다.\n"
                + "소개 · 사용자 인터뷰와 실험으로 제품의 사용성을 개선합니다.\n경험 · 디자인 연구\n기술 · 프로토타이핑";
        if (sources.size() != 3 || !"REFERENCE".equals(reference.path("sourceType").asString())
                || !"프로필".equals(reference.path("name").asString())
                || !"[1]".equals(reference.path("imageNumbers").toString())
                || !"OTHER_TEXT".equals(material.path("sourceType").asString())
                || !facts.equals(material.path("details").path("content").asString())
                || !"GUIDE".equals(guide.path("sourceType").asString())
                || !"지원동기와 소개는 존댓말로 작성하세요.".equals(guide.path("details").path("content").asString())
                || !guide.hasNonNull("guideVersion")) {
            throw new IllegalStateException("Missing profile reference, applicant facts or guide");
        }
        if ("initial".equals(prompt.path("visual").path("phase").asString())) {
            if ((reference.hasNonNull("analysis") && !reference.path("analysis").isEmpty())
                    || !instructions.contains("initial에서 분석이 없으면")
                    || !instructions.contains("표현 방식을 분석해 편집에 적용")) {
                throw new IllegalStateException("Expected inline analysis for the unanalysed reference");
            }
        } else if (!instructions.contains("review에서는 재분석하지 말고")) {
            throw new IllegalStateException("Expected review without repeated analysis");
        }
    }

    /**
     * 합성 레퍼런스와 편집 페이지를 순서대로 확인하고 사진 배치와 제목 잘림을 재현한다.
     * @param prompt 이미지와 분리된 제공자 입력
     * @param imageList 레퍼런스와 현재 페이지 JPEG
     * @param delta 편집 이벤트 수신기
     * @return 대역이 전송한 전체 이벤트
     * @throws IOException 표본을 디코딩할 수 없는 경우
     */
    private static String streamVisualSample(JsonNode prompt, List<String> imageList, Consumer<String> delta)
            throws IOException {
        if (imageList.size() != 2 || prompt.toString().contains("data:image/")) {
            throw new IllegalStateException("Expected separate reference and page images");
        }
        for (int index = 0; index < imageList.size(); index++) {
            String url = imageList.get(index);
            String prefix = "data:image/jpeg;base64,";
            if (!url.startsWith(prefix)) throw new IllegalStateException("Expected JPEG");
            byte[] bytes = Base64.getDecoder().decode(url.substring(prefix.length()));
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
            if (image == null || bytes[0] != -1 || bytes[1] != -40) throw new IllegalStateException("Invalid JPEG");
            // 합성 레퍼런스만 왼쪽 위에 청록색 표식을 둔다.
            int pixel = image.getRGB(image.getWidth() / 20, image.getHeight() / 20);
            boolean teal = (pixel >> 16 & 255) < 60 && (pixel >> 8 & 255) > 100 && (pixel & 255) > 100;
            if (teal != (index == 0)) throw new IllegalStateException("Unexpected image order");
        }
        JsonNode visual = prompt.path("visual");
        JsonNode blocks = prompt.path("content").path("pages").path(0).path("blocks");
        String pageId = prompt.path("selection").path("pageId").asString();
        String message = prompt.path("message").asString();
        String guideReview = JsonMapper.shared().writeValueAsString(Map.of("type", "guide_review",
                "conflict", false)) + "\n";
        List<Map<String, Object>> operationList = new ArrayList<>();
        if ("initial".equals(visual.path("phase").asString())) {
            operationList.add(Map.of("type", "UPDATE_BLOCK", "pageId", pageId,
                    "blockId", blocks.path(0).path("blockId").asString(),
                    "changes", Map.of("x", 0, "y", 0, "width", 44, "height", 55)));
            List<Map<String, Object>> blockList = List.of(
                    sampleBlock(52, 0, 118, message.endsWith("유지") ? 20 : 3, "이서윤", 32),
                    sampleBlock(52, 22, 118, 0.4, "", 0),
                    sampleBlock(52, 28, 118, 24, "지원동기 · 누구나 쉽게 쓰는 서비스를 만들고 싶습니다.", 12),
                    sampleBlock(0, 65, 170, 25, "소개 · 사용자 인터뷰와 실험으로 제품의 사용성을 개선합니다.", 13),
                    sampleBlock(0, 110, 170, 22, "Profile", 30),
                    sampleBlock(0, 134, 170, 0.4, "", 0),
                    sampleBlock(0, 142, 80, 30, "경험 · 디자인 연구", 12),
                    sampleBlock(90, 142, 80, 30, "기술 · 프로토타이핑", 12));
            for (Map<String, Object> block : blockList) {
                operationList.add(Map.of("type", "ADD_BLOCK", "pageId", pageId, "block", block,
                        "index", operationList.size()));
            }
        } else if ("review".equals(visual.path("phase").asString()) && blocks.size() == 9) {
            if (message.endsWith("유지")) {
                return guideReview + JsonMapper.shared().writeValueAsString(
                        Map.of("type", "message_delta", "text", "수정 없음"));
            }
            if (visual.path("diagnostics").isEmpty()) throw new IllegalStateException("Missing clipping report");
            operationList.add(Map.of("type", "UPDATE_BLOCK", "pageId", pageId,
                    "blockId", blocks.path(1).path("blockId").asString(), "changes", Map.of("height", 20)));
        } else {
            throw new IllegalStateException("Unexpected visual phase or page");
        }
        delta.accept(guideReview);
        StringBuilder output = new StringBuilder(guideReview);
        for (Map<String, Object> operation : operationList) {
            String line = JsonMapper.shared().writeValueAsString(Map.of("type", "document_operation",
                    "operation", operation)) + "\n";
            delta.accept(line);
            output.append(line);
        }
        if (message.endsWith("실패") && "review".equals(visual.path("phase").asString())) {
            throw new IllegalStateException("Simulated review failure");
        }
        return output.toString();
    }

    /**
     * 표본의 본문 또는 구분선을 만든다.
     * @param x 왼쪽 위치(mm)
     * @param y 위쪽 위치(mm)
     * @param width 너비(mm)
     * @param height 높이(mm)
     * @param text 빈 문자열이면 구분선
     * @param size 글자 크기(pt)
     * @return 새 식별자가 있는 블록
     */
    private static Map<String, Object> sampleBlock(int x, int y, int width, double height, String text, int size) {
        if (text.isEmpty()) {
            return Map.of("blockId", UUID.randomUUID(), "type", "LINE", "x", x, "y", y,
                    "width", width, "height", height, "color", "#d9dce0");
        }
        return Map.of("blockId", UUID.randomUUID(), "type", "TEXT", "x", x, "y", y,
                "width", width, "height", height, "text", text, "fontSize", size);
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
