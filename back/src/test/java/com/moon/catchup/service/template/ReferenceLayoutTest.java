package com.moon.catchup.service.template;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.template.ReferenceTemplateVo;
import com.moon.catchup.domain.template.TemplateDocumentType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 신뢰할 수 없는 응답에서 서식과 구조만 허용하는지 검사한다. */
public class ReferenceLayoutTest {
    private static final String BLOCK = """
            {"id":1,"title":"기술","x":0,"y":0,"width":90,"height":55}""";
    private static final String RESPONSE = """
            {"candidates":["RESUME","PORTFOLIO"],"tone":"간결한 개조식","rules":"결론부터 작성",
            "pages":[{"orientation":"PORTRAIT","color":"#17365D","fontSize":12,"blocks":[%s,
            {"id":2,"title":"학력","x":90,"y":0,"width":90,"height":55}]}]}""".formatted(BLOCK);

    /** 경계를 공유하는 블록은 허용하고 참조 ID는 입력에서만 가져온다. */
    @Test
    public void preservesTouchingBlocks() {
        ReferenceTemplateVo proposal = ReferenceLayout.read(RESPONSE, List.of(17L), null);
        assertThat(proposal.getGlobal()).containsEntry("references", List.of(17L)).containsEntry("linkOnly", true);
        assertThat(proposal.getPages().getFirst().getBlocks()).hasSize(2);
        assertThat(proposal.getCandidates()).containsExactly(TemplateDocumentType.RESUME, TemplateDocumentType.PORTFOLIO);
    }

    /** 사용자 지정 유형을 AI가 바꾸지 못한다. */
    @Test
    public void rejectsTypeChange() {
        assertThatThrownBy(() -> ReferenceLayout.read(RESPONSE, List.of(1L), TemplateDocumentType.PORTFOLIO))
                .isInstanceOf(ApiException.class);
    }

    /** 본문, 임의 필드, 중복 키, 범위 이탈, 겹침, 식별자 조작을 거부한다. */
    @ParameterizedTest
    @ValueSource(strings = {"기술|가상문 771122", "결론부터 작성|외계회사 12년 경력", "#17365D|#771122",
            "간결한 개조식|가상문", "RESUME|UNKNOWN", "PORTFOLIO|RESUME", "PORTRAIT|INVALID",
            "\"x\":90|\"x\":89", "\"width\":90|\"width\":91", "\"id\":2|\"id\":1",
            "\"height\":55|\"height\":268", "\"fontSize\":12|\"fontSize\":12.1",
            "\"id\":1|\"id\":1,\"photo\":\"data:image/png;base64,TEST\"",
            "\"y\":0|\"y\":1,\"y\":0", "\"id\":2|\"id\":4294967298"})
    public void rejectsUnsafeResponse(String change) {
        String invalid = RESPONSE.replace(change.substring(0, change.indexOf('|')), change.substring(change.indexOf('|') + 1));
        assertThatThrownBy(() -> ReferenceLayout.read(invalid, List.of(1L), null))
                .isInstanceOfSatisfying(ApiException.class,
                        exception -> assertThat(exception.getCode()).isEqualTo(ErrorCode.AI_GENERATION_INVALID_RESPONSE));
    }
}
