package com.moon.catchup.service.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.moon.catchup.domain.export.DocumentExportInputVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TextVo;
import com.moon.catchup.domain.guid.GuidBodyVo;
import com.moon.catchup.domain.guid.GuidEntity;
import com.moon.catchup.domain.guid.GuidType;
import com.moon.catchup.repository.guid.GuidRepository;
import com.moon.catchup.service.guid.GuidImageStorage;
import org.junit.jupiter.api.Test;

/** 합성 자기소개서로 출력 순서와 미저장 문단의 처리만 검증한다. */
public class DocumentExportInputReaderTest {
    /** 저장 순서와 무관하게 문단을 배치하고 질문을 제외하며 빈 문자열과 빈 페이지를 유지한다. */
    @Test
    public void preservesParagraphOrderAndEmptyPages() {
        GuidRepository guidRepository = mock(GuidRepository.class);
        GuidImageStorage guidImageStorage = mock(GuidImageStorage.class);
        GuidEntity guid = new GuidEntity(GuidType.COVER_LETTER, "자기소개서", Map.of(
                "templateStructure", Map.of("pages", List.of(
                        Map.of("headingId", 1, "paragraphIds", List.of(3, 2, 1)),
                        Map.of("headingId", 2, "paragraphIds", List.of(1)))),
                "pages", List.of(Map.of("pageNumber", 1, "question", "지원 동기")),
                "bodies", List.of(GuidBodyVo.of(1, 1, "").toStoredFields(),
                        GuidBodyVo.of(1, 3, "  첫째\n둘째  ").toStoredFields())));
        when(guidRepository.findForShareByGuidId(7L)).thenReturn(Optional.of(guid));

        DocumentExportInputVo input = new DocumentExportInputReader(guidRepository, guidImageStorage).getInput(7L);

        assertThat(input.getTitle()).isEqualTo("자기소개서");
        assertThat(input.getPages()).hasSize(2);
        assertThat(input.getPages().getFirst().getOrientation()).isNull();
        assertThat(input.getPages().getFirst().getElements()).allSatisfy(element -> assertThat(element.getPlacement()).isNull())
                .extracting(element -> ((TextVo) element).getText()).containsExactly("  첫째\n둘째  ", "");
        assertThat(input.getPages().getLast().getElements()).isEmpty();
        verifyNoInteractions(guidImageStorage);
    }
}
