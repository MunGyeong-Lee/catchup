package com.moon.catchup.service.guid;

import static org.assertj.core.api.Assertions.assertThat;

import com.moon.catchup.domain.guid.GuidType;
import com.moon.catchup.domain.source.SourceType;
import org.junit.jupiter.api.Test;

/** 문서와 위치별로 자동 사용 범위를 제한한다. */
public class DocumentMaterialsTest {
    /** 연락처 위치와 경력·경험·자격증 위치에 같은 후보를 일괄 배정하지 않는다. */
    @Test
    public void restrictsCandidatesByHeading() {
        assertThat(DocumentMaterials.types(GuidType.RESUME, "연락처")).isEmpty();
        assertThat(DocumentMaterials.types(GuidType.RESUME, "자격증")).containsExactly(SourceType.CERTIFICATION);
        assertThat(DocumentMaterials.types(GuidType.RESUME, "경력 요약")).containsExactly(SourceType.CAREER_HISTORY);
        assertThat(DocumentMaterials.types(GuidType.PORTFOLIO, "프로젝트")).containsExactly(SourceType.EXPERIENCE);
        assertThat(DocumentMaterials.types(GuidType.COVER_LETTER, "지원 동기"))
                .containsExactly(SourceType.EXPERIENCE, SourceType.CAREER_HISTORY);
    }
}
