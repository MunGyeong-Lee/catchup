package com.moon.catchup.service.source;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.repository.source.SourceRepository;
import com.moon.catchup.service.ai.AiParagraphGenerationProvider;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockMultipartFile;

/** 외부 호출 이전의 파일 제한 및 제공자 응답 검증을 확인한다. */
public class SourceExtractionServiceTest {
    private final AiParagraphGenerationProvider provider = mock(AiParagraphGenerationProvider.class);
    private final SourceRepository repository = mock(SourceRepository.class);
    private final SourceExtractionService service = new SourceExtractionServiceImpl(new SourceAttachmentValidator(),
            this.provider, this.repository);

    /** 실제 PDF 문서를 지정한 쪽수로 만든다. */
    private MockMultipartFile pdf(int pages) throws IOException {
        try (PDDocument document = new PDDocument()) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            for (int index = 0; index < pages; index++) document.addPage(new PDPage());
            document.save(output);
            return new MockMultipartFile("file", "sample.pdf", "application/pdf", output.toByteArray());
        }
    }

    /** 허위 형식, 빈 파일, 파일 크기 및 PDF 쪽수 제한을 먼저 검사한다. */
    @Test
    public void rejectsFilesBeforeCallingProvider() throws IOException {
        for (byte[] bytes : new byte[][] {new byte[0], new byte[32], "%PDF-1.7".getBytes()}) {
            MockMultipartFile invalid = new MockMultipartFile("file", "sample.pdf", "application/pdf", bytes);
            assertThatThrownBy(() -> this.service.extract(invalid)).isInstanceOf(ApiException.class)
                    .hasMessage(ErrorCode.VALIDATION_FAILED.name());
        }
        MockMultipartFile large = new MockMultipartFile("file", "sample.png", "image/png", new byte[20971521]);
        assertThatThrownBy(() -> this.service.extract(large)).hasMessage(ErrorCode.PAYLOAD_TOO_LARGE.name());
        assertThatThrownBy(() -> this.service.extract(pdf(11))).hasMessage(ErrorCode.VALIDATION_FAILED.name());
        verifyNoInteractions(this.provider, this.repository);
    }

    /** 유형 위조, 원문 누락, 예상 외 필드 및 값 타입을 거절한다. */
    @ParameterizedTest
    @ValueSource(strings = {"invalid", "{}", "{\"candidates\":[]} {}", "{\"candidates\":[],\"candidates\":[]}", "{\"candidates\":[{\"sourceType\":\"REFERENCE\"}]}",
            "{\"candidates\":[{\"sourceType\":\"OTHER_TEXT\",\"sourceName\":\"글\",\"evidence\":\" \",\"content\":\"글\"}]}",
            "{\"candidates\":[{\"sourceType\":\"OTHER_TEXT\",\"sourceName\":\"글\",\"evidence\":\"글\",\"content\":7}]}",
            "{\"candidates\":[{\"sourceType\":\"GUIDE\",\"sourceName\":\"지침\",\"evidence\":\"글\",\"content\":\"글\"}]}",
            "{\"candidates\":[],\"extra\":true}"})
    public void rejectsInvalidResponse(String output) {
        when(this.provider.extractSources(anyList(), anyMap())).thenReturn(output);
        assertThatThrownBy(() -> this.service.extract(pdf(1))).isInstanceOf(ApiException.class)
                .hasMessage(ErrorCode.AI_GENERATION_INVALID_RESPONSE.name());
        verifyNoInteractions(this.repository);
    }
}
