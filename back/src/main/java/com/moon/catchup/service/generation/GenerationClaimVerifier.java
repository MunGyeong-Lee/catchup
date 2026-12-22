package com.moon.catchup.service.generation;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AI가 붙인 키와 별개로 문장 안의 수치·식별어와 한국어 핵심어를 해당 키의 원문과 대조한다.
 * <p>조사와 서술 어미, 연결 표현은 허용하되 출처에 없는 고유명사나 성과를 추측하지 않는다.
 * 문장 전체의 의미를 증명할 수 없으므로 확인이 어려운 단어는 생략 대상으로 처리한다.
 */
public final class GenerationClaimVerifier {
    private static final Pattern FACT_BOUNDARY = Pattern.compile(" +· +|(?<=[.!?;])\\s+|(?<=지만)[, ]+|\\R+");
    private static final Pattern UNFINISHED = Pattern.compile(
            "않았|않음|않는|못했|못하|못함|못한|못해|미달|미완료|불가|예정|할\\s*계획|하기로\\s*했"
            + "|실패(?:했|함|하였|하여|하고|로|$|[.!?,;])");
    private static final Pattern PLANNING_WORK = Pattern.compile(
            "계획(?:서)?(?:을|를|의)?\\s*(?:수립|작성|세우|세웠|마련|수정|검토|정리|기획)");
    private static final Pattern NUMBER = Pattern.compile("[+-]?\\d+(?:[.,:/-]\\d+)*(?:%|ms|kg)?");
    private static final Pattern TOKEN = Pattern.compile(
            "[a-z][a-z0-9]*(?:[.+#/-][a-z0-9]+|[+#])*|[+-]?\\d+(?:[.,:/-]\\d+)*(?:%|ms|kg|배|건|명|회|원|만|억|초|년|월|일|시간|분|개월)?|[가-힣]+");
    private static final Pattern ENDING = Pattern.compile(
            "(?:했습니다|하였습니다|하겠습니다|하였고|했으며|했지만|했어요|됐습니다|되었습니다|였습니다|이었습니다|"
            + "입니다|합니다|했습니다만|하면서|하도록|하기|해온|해서|하여|하고|했고|하며|했던|하는|했을|한|해|"
            + "으로부터|으로써|에서는|에서도|에서|에게|으로|까지|부터|보다|에는|와|과|를|을|의|에|은|는|가|이|로|도|만)$");
    private static final Set<String> CONNECTORS = Set.of(
            "저", "제", "이", "그", "이를", "그후", "당시", "먼저", "이후", "이어", "다음", "그리고", "또한", "이에",
            "특히", "다시", "나아가", "그래서", "위해", "위한", "통해", "바탕", "덕분", "과정", "중", "직접", "함께",
            "결과", "경험", "때", "한", "수", "있었습니다", "있도록", "했습니다", "하였습니다", "했습니다만",
            "하게", "되었고", "됐습니다", "하게끔", "하게된", "데", "더", "나서", "뒤", "점", "것",
            "후", "작업", "부분", "방식", "다음으로", "또", "바로", "따라", "다른", "대해", "관련", "기반");
    private static final List<Set<String>> EQUIVALENTS = List.of(
            Set.of("감소", "절감", "줄였습니다", "줄이고", "줄이기", "줄인", "줄여", "줄어들었습니다", "줄였고", "낮췄습니다", "단축"),
            Set.of("증가", "늘렸습니다", "높였습니다", "높였고", "늘리고", "늘려", "높이기", "늘었습니다"),
            Set.of("수립", "세웠습니다", "세우고", "세워", "세웠고"),
            Set.of("제거", "없앴습니다", "없애", "없애고", "없앴고"),
            Set.of("확인", "점검", "살폈습니다", "살펴보았습니다", "살펴봤습니다"),
            Set.of("개선", "개선했습니다", "개선했고", "개선했으며"),
            Set.of("찾았습니다", "발견", "찾아", "찾았고"),
            Set.of("변경", "바꿨습니다", "바꾸고", "바꿔", "바꿨고"),
            Set.of("구축", "만들었습니다", "만들고", "만들어"),
            Set.of("처리", "처리했습니다", "처리했고"));

    /** 정적 대조만 지원한다. */
    private GenerationClaimVerifier() {
    }

    /**
     * 하나의 출처로 뒷받침되는 한 문장만 허용한다.
     * @param sentence 키를 제거한 AI 본문
     * @param fact 같은 대상에서 해당 키에 연결한 사실
     * @return 숫자 및 기술명이 정확히 일치하고 출처와 공유하는 핵심어가 있는지 여부
     */
    public static boolean supports(String sentence, String fact) {
        String supportedFact = completedFacts(sentence, fact);
        if (supportedFact.isBlank()) return false;
        if (sentence.matches(".*[.!?]\\s+.+") || sentence.matches(".*[\\p{L}&&[^a-zA-Z가-힣]].*")) return false;
        Matcher numbers = NUMBER.matcher(sentence);
        int offset = 0;
        while (numbers.find()) {
            int position = supportedFact.indexOf(numbers.group(), offset);
            if (position < 0) return false;
            offset = position + numbers.group().length();
        }
        Set<String> sourceWords = words(supportedFact);
        Set<String> claimWords = words(sentence);
        if (claimWords.isEmpty() || !sourceWords.containsAll(claimWords)) return false;
        return claimWords.stream().anyMatch(word -> word.length() > 1);
    }

    /**
     * 소스 필드와 문장을 분리해 미달성·예정인 항목만 근거에서 뺀다.
     * 실패 알림과 실패 거래의 실패는 작업 대상이다. 계획 수립은 계획 자체를 다룬 문장만 뒷받침한다.
     * @param sentence 검증할 문장
     * @param fact 선택한 근거 원문
     * @return 완료된 작업을 대조할 때 사용할 원문 범위
     */
    private static String completedFacts(String sentence, String fact) {
        List<String> factList = new ArrayList<>();
        for (String field : FACT_BOUNDARY.split(fact)) {
            String clause = field.strip();
            if (UNFINISHED.matcher(clause).find()) continue;
            if (clause.contains("계획") && !clause.equals("계획") && !(PLANNING_WORK.matcher(clause).find()
                    && PLANNING_WORK.matcher(sentence).find())) continue;
            factList.add(clause);
        }
        return String.join(" · ", factList);
    }

    /**
     * 날짜와 소수, 단위, 기술명은 한 단위로 유지하고 한국어의 조사와 어미만 정규화한다.
     * @param text 원문 또는 검증할 한 문장
     * @return 문장에 들어 있는 사실 단어
     */
    private static Set<String> words(String text) {
        Set<String> result = new HashSet<>();
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        Matcher matcher = TOKEN.matcher(normalized);
        while (matcher.find()) {
            String word = matcher.group();
            // 단독 명사 제목은 연결어와 구분하고 두 글자 명사의 끝 음절을 조사로 오인하지 않는다.
            if (CONNECTORS.contains(word)) {
                if (normalized.equals(word)) result.add(word);
                continue;
            }
            String stem = word.matches("[가-힣]+") ? ENDING.matcher(word).replaceFirst("") : word;
            if (word.length() == 2 && stem.length() == 1 && !CONNECTORS.contains(stem)) stem = word;
            if (stem.isEmpty() || CONNECTORS.contains(stem)) continue;
            for (Set<String> synonyms : EQUIVALENTS) {
                if (synonyms.contains(word) || synonyms.contains(stem)) {
                    stem = synonyms.iterator().next();
                    break;
                }
            }
            result.add(stem);
        }
        return result;
    }
}
