package com.moon.catchup.service.guid;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import com.moon.catchup.domain.guid.GuidSummaryVo;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Page;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** PostgreSQL에 저장된 가이드의 정렬과 페이지 경계를 검증한다. */
@SpringBootTest
@Transactional
public class GuidListIntegrationTest {
    @Autowired private GuidService guidService;
    @Autowired private JdbcTemplate jdbcTemplate;

    /** 생성 시각과 식별자 순서를 적용하고 동률의 페이지를 반복 조회해도 순서를 유지한다. */
    @Test
    public void keepsRegistrationOrderAcrossPageBoundaries() {
        String newerTime = "2026-11-21T10:00:00Z";
        long lowerId = this.insertGuide("같은 시각 첫 가이드", newerTime);
        long higherId = this.insertGuide("같은 시각 다음 가이드", newerTime);
        long olderId = this.insertGuide("먼저 생성된 가이드", "2026-11-20T10:00:00Z");

        Page<GuidSummaryVo> firstPage = this.guidService.list(1, 20);
        assertThat(firstPage.getContent()).extracting(GuidSummaryVo::getGuidId)
                .containsExactly(higherId, lowerId, olderId);
        assertThat(firstPage.getContent().getFirst().getUpdatedAt())
                .isEqualTo(Instant.parse("2026-11-22T10:00:00Z"));
        assertThat(firstPage.getTotalElements()).isEqualTo(3);
        assertThat(firstPage.getTotalPages()).isEqualTo(1);

        assertThat(this.guidService.list(1, 1).getContent()).extracting(GuidSummaryVo::getGuidId)
                .containsExactly(higherId);
        assertThat(this.guidService.list(2, 1).getContent()).extracting(GuidSummaryVo::getGuidId)
                .containsExactly(lowerId);
        assertThat(this.guidService.list(2, 1).getContent()).extracting(GuidSummaryVo::getGuidId)
                .containsExactly(lowerId);
        assertThat(this.guidService.list(3, 1).getContent()).extracting(GuidSummaryVo::getGuidId)
                .containsExactly(olderId);

        Page<GuidSummaryVo> beyondEndPage = this.guidService.list(4, 1);
        assertThat(beyondEndPage.getContent()).isEmpty();
        assertThat(beyondEndPage.getTotalElements()).isEqualTo(3);
        assertThat(beyondEndPage.getTotalPages()).isEqualTo(3);

        Page<GuidSummaryVo> beyondJpaOffsetPage = this.guidService.list(Integer.MAX_VALUE, 20);
        assertThat(beyondJpaOffsetPage.getContent()).isEmpty();
        assertThat(beyondJpaOffsetPage.getNumber()).isEqualTo(Integer.MAX_VALUE - 1);
        assertThat(beyondJpaOffsetPage.getTotalElements()).isEqualTo(3);
    }

    /** 저장된 가이드가 없으면 전체 건수가 0인 빈 페이지를 반환한다. */
    @Test
    public void returnsEmptyPageWhenNoGuidesExist() {
        Page<GuidSummaryVo> page = this.guidService.list(1, 20);

        assertThat(page.getContent()).isEmpty();
        assertThat(page.getTotalElements()).isZero();
        assertThat(page.getTotalPages()).isZero();
    }

    /**
     * 목록 검증에 필요한 생성 시각을 지정해 가이드를 저장한다.
     *
     * @param title 테스트 가이드 제목
     * @param createdAt 가이드 생성 시각
     * @return 저장된 가이드 식별자
     */
    private long insertGuide(String title, String createdAt) {
        return this.jdbcTemplate.queryForObject("""
                INSERT INTO guids (guid_type, template_id, title, status, structure_version, content, created_at, updated_at)
                VALUES ('RESUME', 1, ?, 'DRAFT', 1, '{}', CAST(? AS timestamptz), '2026-11-22T10:00:00Z')
                RETURNING guid_id
                """, Long.class, title, createdAt);
    }
}
