package com.moon.catchup.domain.ai;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.Getter;

/** 호출자가 지정한 대상과 생성이 완료된 한 문단을 보관한다. */
@Getter
public final class AiGeneratedParagraphVo {
    private static final Pattern LINE_BREAK = Pattern.compile("\\R");

    private final UUID targetId;
    private final String paragraph;

    private AiGeneratedParagraphVo(UUID targetId, String paragraph) {
        this.targetId = targetId;
        this.paragraph = paragraph;
    }

    /**
     * 대상 ID와 줄바꿈 없이 한 문단으로 완성된 본문을 묶는다.
     *
     * @param targetId 호출자가 지정한 대상 ID
     * @param paragraph 앞뒤 공백을 제거할 한 문단의 본문
     * @return 생성 결과
     * @throws NullPointerException 대상 ID가 없는 경우
     * @throws ApiException 본문이 비어 있거나 내부에 줄바꿈이 있는 경우
     */
    public static AiGeneratedParagraphVo of(UUID targetId, String paragraph) {
        Objects.requireNonNull(targetId, "A generation target ID is required.");
        String body = paragraph == null ? "" : paragraph.strip();
        if (body.isBlank() || LINE_BREAK.matcher(body).find()) {
            throw new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
        }
        return new AiGeneratedParagraphVo(targetId, body);
    }
}
