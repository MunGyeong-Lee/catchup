package com.moon.catchup.service.generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.generation.GenerationTargetVo;
import com.moon.catchup.domain.guid.CoverLetterGuidContentVo;
import com.moon.catchup.domain.guid.GuidType;
import com.moon.catchup.domain.guid.GuidVo;
import com.moon.catchup.repository.source.SourceRepository;
import com.moon.catchup.service.guid.GuidService;
import com.moon.catchup.service.guid.PortfolioReferenceService;
import org.junit.jupiter.api.Test;

/** 생성 입력 조립 전 잘못된 대상 요청을 거부하는 조건을 검증한다. */
public class GenerationInputServiceTest {
    private final GuidService guidService = mock(GuidService.class);
    private final SourceRepository sourceRepository = mock(SourceRepository.class);
    private final GenerationInputService generationInputService =
            new GenerationInputService(this.guidService, this.sourceRepository, mock(PortfolioReferenceService.class));

    /** 비어 있거나 중복된 선택 목록은 전체 생성으로 해석하지 않는다. */
    @Test
    public void rejectsEmptyNullAndDuplicateSelectionsBeforeReadingGuide() {
        GenerationTargetVo target = GenerationTargetVo.ofBlock(1, 1);
        this.assertInvalidSelection(null);
        this.assertInvalidSelection(List.of());
        this.assertInvalidSelection(Arrays.asList(target, null));
        this.assertInvalidSelection(List.of(target, target));

        verifyNoInteractions(this.guidService, this.sourceRepository);
    }

    /** 페이지와 ID가 같아도 가이드 유형이 다른 대상은 거부한다. */
    @Test
    public void rejectsWrongTargetKindAndUnknownPage() {
        CoverLetterGuidContentVo content = CoverLetterGuidContentVo.from(Map.of(
                "templateStructure", Map.of("pages", List.of(Map.of("headingId", 1, "paragraphIds", List.of(4)))),
                "pages", List.of(Map.of("pageNumber", 1, "question", "지원 동기", "paragraphs",
                        List.of(Map.of("paragraphId", 4, "guidelines", ""))))));
        when(this.guidService.get(1L)).thenReturn(GuidVo.of(GuidType.COVER_LETTER, "가이드", content));

        this.assertInvalidSelection(List.of(GenerationTargetVo.ofBlock(1, 4)));
        this.assertInvalidSelection(List.of(GenerationTargetVo.ofParagraph(2, 4)));
        this.assertInvalidSelection(List.of(GenerationTargetVo.ofParagraph(1, 0)));
        this.assertInvalidSelection(List.of(GenerationTargetVo.ofParagraph(0, 4)));

        verifyNoInteractions(this.sourceRepository);
    }

    /**
     * 지정된 위치 목록이 대상 검증 오류를 일으키는지 확인한다.
     * @param targetList 거부해야 하는 대상 목록
     */
    private void assertInvalidSelection(List<GenerationTargetVo> targetList) {
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> this.generationInputService.createForSelected(1L, targetList))
                .satisfies(error -> assertThat(error.getCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }
}
