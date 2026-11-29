package com.moon.catchup.controller.source.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.exc.UnrecognizedPropertyException;
import tools.jackson.databind.json.JsonMapper;

/** 소스 수정의 유형 선택과 내부 상세 입력 변환을 검증한다. */
public class SourceUpdateRequestTest {
    private final JsonMapper jsonMapper = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    /** 자격증 이름은 최상위 입력에서 받고 공통 소스 이름과 구분해 전달한다. */
    @Test
    public void convertsCertificateFieldsToInternalDetails() {
        SourceUpdateRequest request = this.jsonMapper.readValue("""
                {
                  "certificate_name": "자격증 이름",
                  "issued_on": "2026-11-01",
                  "source_type": "CERTIFICATION",
                  "name": "자료 이름",
                  "remove_attachment_ids": null
                }
                """, SourceUpdateRequest.class);

        assertThat(request).isInstanceOf(CertificationUpdateRequest.class);
        assertThat(request.getName()).isEqualTo("자료 이름");
        assertThat(request.getRemoveAttachmentIds()).isEmpty();
        assertThat(request.toDetails())
                .containsEntry("name", "자격증 이름")
                .containsEntry("issuedOn", LocalDate.of(2026, 11, 1))
                .doesNotContainKey("certificate_name");
    }

    /** 다른 유형의 필드를 보내면 선택된 수정 DTO의 미정의 키로 거절한다. */
    @Test
    public void rejectsFieldsForAnotherSourceType() {
        assertThatThrownBy(() -> this.jsonMapper.readValue("""
                {"source_type":"OTHER_TEXT","name":"자료 이름","content":"본문","issued_on":"2026-11-01"}
                """, SourceUpdateRequest.class))
                .isInstanceOf(UnrecognizedPropertyException.class)
                .hasMessageContaining("issued_on");
    }
}
