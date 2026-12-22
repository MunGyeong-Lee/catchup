package com.moon.catchup.service.guid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moon.catchup.common.http.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 구조 제안에서 허용한 항목과 순서만 유지하는지 확인한다. */
public class DocumentOutlineTest {
    /** AI가 고른 순서를 보존한다. */
    @Test
    public void preservesOrder() {
        assertThat(DocumentOutline.read("""
                {"headings":["프로젝트","기술"]}
                """)).containsExactly("프로젝트", "기술");
    }

    /**
     * 빈 구조, 중복, 임의 본문, 과다 항목과 잘못된 JSON을 거부한다.
     * @param output 잘못된 응답
     */
    @ParameterizedTest
    @ValueSource(strings = {"", "{}", "{\"headings\":[]}", "{\"headings\":[\"본문\"]}",
            "{\"headings\":[\"기술\",\"기술\"]}", "{\"headings\":[\"기술\"],\"body\":\"본문\"}",
            "{\"headings\":[\"기술\",\"학력\",\"프로젝트\",\"경력 요약\",\"주요 경험\",\"주요 성과\"]}"})
    public void rejectsInvalidOutline(String output) {
        assertThatThrownBy(() -> DocumentOutline.read(output)).isInstanceOf(ApiException.class);
    }
}
