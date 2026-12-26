package com.moon.catchup.domain.document;

import java.util.HashSet;
import java.util.List;
import java.util.Map;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import lombok.Getter;

/** 문서 전체 저장에 사용하는 편집 내용과 연결 대상을 보관한다. */
@Getter
public final class DocumentEditVo {
    private final String title;
    private final Long templateId;
    private final Map<String, Object> content;
    private final List<Long> sourceIds;

    private DocumentEditVo(String title, Long templateId, Map<String, Object> content, List<Long> sourceIds) {
        this.title = title;
        this.templateId = templateId;
        this.content = content;
        this.sourceIds = sourceIds;
    }

    /** 소스 중복을 검사하고 요청 순서를 보존한다.
     * @param title 제목
     * @param templateId 템플릿 출처
     * @param content 등록 시 생략 가능한 본문
     * @param sourceIds 연결할 소스
     * @return 편집 정보
     */
    public static DocumentEditVo of(String title, Long templateId, Map<String, Object> content, List<Long> sourceIds) {
        List<Long> sourceIdList = sourceIds == null ? List.of() : List.copyOf(sourceIds);
        if (new HashSet<>(sourceIdList).size() != sourceIdList.size()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED);
        }
        return new DocumentEditVo(title.strip(), templateId, content, sourceIdList);
    }
}
