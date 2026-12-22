package com.moon.catchup.service.generation;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

import com.moon.catchup.domain.generation.GenerationQualityVo;
import com.moon.catchup.domain.generation.GenerationTargetVo;

/** 작업 전체의 추가 호출 한도와 위치별 검사 결과를 관리한다. */
public final class GenerationQuality {
    private static final int LIMIT = 2;
    private static final Pattern DISCONNECTED = Pattern.compile("^(그 결과|이로 인해|따라서|앞서 언급한|이러한 경험을 통해)(?:[ ,.，]|$).*",
            Pattern.DOTALL);
    private final Set<String> accepted = new HashSet<>();
    private final BooleanSupplier current;
    private final Map<GenerationTargetVo, Check> checks = new HashMap<>();
    private int calls;

    /**
     * 위치별로 독립된 검사 기록을 연다.
     * @param position 요청에서 허용한 위치
     * @return 해당 위치의 검사
     */
    public Check check(GenerationTargetVo position) {
        return this.checks.computeIfAbsent(position, ignored -> new Check());
    }

    /**
     * 응답 본문을 포함하지 않고 진단이 있는 위치만 추린다.
     * @return 위치별 진단
     */
    public Map<GenerationTargetVo, GenerationQualityVo> reports() {
        Map<GenerationTargetVo, GenerationQualityVo> reports = new HashMap<>();
        this.checks.forEach((position, check) -> {
            if (check.result() != null) reports.put(position, check.result());
        });
        return Map.copyOf(reports);
    }

    /**
     * 보정 직전에 요청자와 문서 버전을 재확인한다.
     * @param current 현재 작업으로 쓰기가 가능한지 확인하는 검사
     */
    public GenerationQuality(BooleanSupplier current) {
        this.current = current;
    }

    /** 한 위치에서만 원인을 누적하고 매 응답마다 남은 문제를 새로 계산한다. */
    public final class Check {
        private final Set<String> detected = new LinkedHashSet<>();
        private final Set<String> remaining = new LinkedHashSet<>();
        private int attempts;

        /** 이전 응답에서 발견한 원인은 남기고 재검사를 시작한다. */
        public void begin() {
            this.remaining.clear();
        }

        /**
         * 검증한 문구와 실제 출력 초과 줄 수를 검사한다. 같은 근거의 서로 다른 기여와 성과는 허용한다.
         * @param evidence 현재 응답만으로 다시 계산한 근거
         * @param text 고정 문구를 제외한 생성 결과
         * @param preceding 앞 문맥 존재 여부
         * @param overflow 초과 줄 수
         */
        public void inspect(GenerationEvidence evidence, String text, boolean preceding, int overflow) {
            if (evidence.hasDuplicate()) this.detected.add("중복 · 같은 문구를 한 번만 남겼어요.");
            if (evidence.result().isOmitted()) {
                String reason = "근거 불일치 · 선택한 소스로 확인할 수 없는 문장이 있어요.";
                if (evidence.isFullyOmitted()) this.reject(reason);
                else this.detected.add(reason + " 해당 문장은 제외했어요.");
            }
            String normalized = normalize(text);
            if (normalized.isEmpty()) this.reject("누락 · 작성할 내용이 비어 있어요.");
            if (!preceding && DISCONNECTED.matcher(normalized).matches()) {
                this.reject("문맥 단절 · 앞선 설명 없이 결과를 가리켜요.");
            }
            if (GenerationQuality.this.accepted.contains(normalized)) {
                this.reject("중복 · 앞 위치의 본문과 같아요.");
            }
            if (overflow > 0) this.reject("잘림 · 출력 영역을 " + overflow + "줄 초과해요.");
        }

        /**
         * 응답을 반영할 수 없는 이유를 남긴다.
         * @param reason 사용자에게 보여 줄 원문 없는 진단
         */
        public void reject(String reason) {
            this.detected.add(reason);
            this.remaining.add(reason);
        }

        /**
         * 문제가 남은 경우에만 추가 요청 한 건을 예약한다. 연결 오류는 호출부에서 즉시 전파한다.
         * @return 추가 요청 가능 여부
         */
        public boolean retry() {
            if (this.remaining.isEmpty() || GenerationQuality.this.calls >= LIMIT) return false;
            if (!GenerationQuality.this.current.getAsBoolean()) {
                this.reject("문서가 변경되어 보정을 중단했어요.");
                return false;
            }
            GenerationQuality.this.calls++;
            this.attempts++;
            return true;
        }

        /** @return 현재 후보에 해결되지 않은 문제가 있는지 여부 */
        public boolean hasRemaining() {
            return !this.remaining.isEmpty();
        }

        /**
         * 간결화 요청을 마쳤거나 다른 위치에서 호출 한도를 소진하면 로컬 보정을 시도한다.
         * @param overflow 보정 전 초과 줄 수
         * @return 로컬 서식 및 배치 조정 단계에 도달했는지 여부
         */
        public boolean shouldFit(int overflow) {
            if (overflow <= 0 || this.attempts == 0 && GenerationQuality.this.calls < LIMIT) return false;
            this.detected.add("잘림 · 출력 영역을 " + overflow + "줄 초과해요.");
            return true;
        }

        /** @return 현재 위치에만 적용하는 다음 요청의 보정 지침 */
        public String instructions() {
            return "\n현재 대상만 다시 작성하세요. " + String.join(" ", this.remaining)
                    + " 중복을 제거하고 사실을 유지하며 간결하게 쓰세요. 기존 서식과 배치를 지키세요.";
        }

        /**
         * 통과한 본문만 다음 위치의 중복 비교에 사용한다.
         * @param text 현재 생성 문구
         * @return 반영 가능 여부
         */
        public boolean accept(String text) {
            if (!this.remaining.isEmpty()) return false;
            GenerationQuality.this.accepted.add(normalize(text));
            return true;
        }

        /** @return 문제가 없으면 null, 아니면 위치별 진단과 호출 수 */
        public GenerationQualityVo result() {
            return this.detected.isEmpty() ? null
                    : GenerationQualityVo.of(List.copyOf(this.detected), List.copyOf(this.remaining), this.attempts);
        }
    }

    /**
     * 줄바꿈과 띄어쓰기 차이를 정규화한다.
     * @param text 검증된 본문
     * @return 비교 문구
     */
    private static String normalize(String text) {
        return text.strip().replaceAll("\\s+", " ");
    }
}
